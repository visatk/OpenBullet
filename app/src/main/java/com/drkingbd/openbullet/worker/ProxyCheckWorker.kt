package com.drkingbd.openbullet.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.drkingbd.openbullet.data.local.OpenBulletDatabase
import com.drkingbd.openbullet.data.local.ProxyCheckUpdate
import com.drkingbd.openbullet.data.local.WordlistFileStore
import com.drkingbd.openbullet.data.source.LocalWorkspaceDataSource
import com.drkingbd.openbullet.data.source.RoomWorkspaceDataSource
import com.drkingbd.openbullet.di.DefaultDispatcherProvider
import com.drkingbd.openbullet.model.ProxyItem
import com.drkingbd.openbullet.model.ProxyStatus
import com.drkingbd.openbullet.network.DynamicParallelTaskEngine
import com.drkingbd.openbullet.network.HttpExecutionEngine
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ProxyCheckWorker(
    appContext: Context,
    params: WorkerParameters,
    private val localDataSource: LocalWorkspaceDataSource
) : CoroutineWorker(appContext, params) {

    constructor(appContext: Context, params: WorkerParameters) : this(
        appContext = appContext,
        params = params,
        localDataSource = RoomWorkspaceDataSource(
            db = OpenBulletDatabase.getInstance(appContext),
            wordlistFileStore = WordlistFileStore(appContext),
            dispatchers = DefaultDispatcherProvider()
        )
    )

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return BackgroundKeepAliveHelper.buildForegroundInfo(
            context = applicationContext,
            workId = id,
            notificationId = BackgroundKeepAliveHelper.PROXY_CHECK_NOTIFICATION_ID,
            title = "OpenBullet • Proxy Checker",
            contentText = "Checking proxies over raw TCP tunnels...",
            progressCurrent = 0,
            progressTotal = 0
        )
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val settings = localDataSource.getSettingsSnapshot()
        val timeoutSec = (settings?.requestTimeoutSec ?: 8).coerceIn(2, 15)
        val keepAwake = settings?.keepAwakeEnabled ?: true
        val initialDoP = (settings?.botsCount ?: DEFAULT_PROXY_CHECK_DOP).coerceIn(MIN_PROXY_CHECK_DOP, MAX_PROXY_CHECK_DOP)
        val probeUrl = inputData.getString(KEY_PROBE_URL)
            ?.takeIf { it.isNotBlank() }
            ?: settings?.proxyJudgeUrl?.takeIf { it.isNotBlank() }
            ?: "https://httpbin.org/ip"

        val proxies = localDataSource.getAllProxiesSnapshot()
        if (proxies.isEmpty()) {
            return@withContext Result.success(workDataOf(KEY_CHECKED to 0, KEY_TOTAL to 0))
        }

        try {
            setForeground(
                BackgroundKeepAliveHelper.buildForegroundInfo(
                    context = applicationContext,
                    workId = id,
                    notificationId = BackgroundKeepAliveHelper.PROXY_CHECK_NOTIFICATION_ID,
                    title = "OpenBullet • Proxy Checker",
                    contentText = "Checking ${proxies.size} proxies (DoP=$initialDoP)...",
                    progressCurrent = 0,
                    progressTotal = proxies.size
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Foreground promotion may be restricted by OEM background limits; continue execution
        }

        BackgroundKeepAliveHelper.withKeepAwakeLocks(applicationContext, enabled = keepAwake) {
            val checked = AtomicInteger(0)
            val lastProgressMs = AtomicLong(0L)
            val pendingUpdates = ConcurrentLinkedQueue<ProxyCheckUpdate>()
            val flushMutex = Mutex()
            val uiMutex = Mutex()
            var lastPublishedProgress = -1
            var lastNotifiedProgress = -1
            var lastNotifiedAtMs = 0L
            val taskEngine = DynamicParallelTaskEngine<ProxyItem>(
                initialDoP = initialDoP,
                minDoP = MIN_PROXY_CHECK_DOP,
                maxDoP = MAX_PROXY_CHECK_DOP,
                adaptiveScalingEnabled = true,
                dispatcher = Dispatchers.IO
            )

            suspend fun flushPendingUpdates(force: Boolean) {
                if (!force && pendingUpdates.size < BATCH_FLUSH_THRESHOLD) return
                flushMutex.withLock {
                    if (!force && pendingUpdates.size < BATCH_FLUSH_THRESHOLD) return@withLock
                    val batch = mutableListOf<ProxyCheckUpdate>()
                    while (true) {
                        val next = pendingUpdates.poll() ?: break
                        batch.add(next)
                    }
                    if (batch.isNotEmpty()) {
                        localDataSource.updateProxyCheckResultsBatch(batch)
                    }
                }
            }

            try {
                coroutineScope {
                    val settingsWatcherJob = launch {
                        localDataSource.settingsFlow.collect { latest ->
                            if (latest != null) {
                                val nextDoP = latest.botsCount.coerceIn(MIN_PROXY_CHECK_DOP, MAX_PROXY_CHECK_DOP)
                                if (nextDoP != taskEngine.currentTargetDoP) {
                                    taskEngine.setTargetDoP(nextDoP)
                                }
                            }
                        }
                    }

                    taskEngine.executeAll(
                        items = proxies,
                        startIndex = 0,
                        shouldContinue = { !isStopped }
                    ) { _, _, proxy ->
                        val (status, pingMs, info) = HttpExecutionEngine.checkProxySuspend(
                            proxy = proxy,
                            timeoutSec = timeoutSec,
                            probeUrl = probeUrl
                        )
                        taskEngine.recordTaskOutcome(
                            latencyMs = (pingMs ?: (timeoutSec * 1000)).toLong(),
                            isCongestedOrRateLimited = status == ProxyStatus.BAD || status == ProxyStatus.BANNED
                        )
                        pendingUpdates.add(
                            ProxyCheckUpdate(
                                id = proxy.id,
                                status = status.name,
                                pingMs = pingMs,
                                country = info
                            )
                        )
                        val done = checked.incrementAndGet()
                        val now = System.currentTimeMillis()
                        val prev = lastProgressMs.get()
                        val isFinal = done == proxies.size
                        val shouldReportProgress = isFinal ||
                            (done % 2 == 0 && now - prev >= 200L && lastProgressMs.compareAndSet(prev, now))
                        val maybeNotify = isFinal || done % 5 == 0

                        if (pendingUpdates.size >= BATCH_FLUSH_THRESHOLD || shouldReportProgress) {
                            flushPendingUpdates(force = true)
                        }
                        if (shouldReportProgress || maybeNotify) {
                            // Serialize WorkManager UI updates from concurrent workers and keep
                            // published progress monotonic so stale workers cannot overwrite newer state.
                            uiMutex.withLock {
                                if (shouldReportProgress && done > lastPublishedProgress) {
                                    lastPublishedProgress = done
                                    setProgress(workDataOf(KEY_CHECKED to done, KEY_TOTAL to proxies.size))
                                }
                                if (maybeNotify &&
                                    done > lastNotifiedProgress &&
                                    (isFinal || now - lastNotifiedAtMs >= 1000L)
                                ) {
                                    lastNotifiedProgress = done
                                    lastNotifiedAtMs = now
                                    try {
                                        setForeground(
                                            BackgroundKeepAliveHelper.buildForegroundInfo(
                                                context = applicationContext,
                                                workId = id,
                                                notificationId = BackgroundKeepAliveHelper.PROXY_CHECK_NOTIFICATION_ID,
                                                title = "OpenBullet • Proxy Checker",
                                                contentText = "Checked $done / ${proxies.size} proxies (DoP=${taskEngine.currentEffectiveDoP})",
                                                progressCurrent = done,
                                                progressTotal = proxies.size
                                            )
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (_: Throwable) {
                                        // Non-fatal notification update failure
                                    }
                                }
                            }
                        }
                    }

                    settingsWatcherJob.cancel()
                }
            } finally {
                withContext(NonCancellable) {
                    flushPendingUpdates(force = true)
                }
            }

            Result.success(workDataOf(KEY_CHECKED to checked.get(), KEY_TOTAL to proxies.size))
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "openbullet_proxy_check"
        const val WORK_TAG = "proxy_check_tag"
        const val KEY_PROBE_URL = "probe_url"
        const val KEY_CHECKED = "checked"
        const val KEY_TOTAL = "total"
        private const val BATCH_FLUSH_THRESHOLD = 8
        private const val DEFAULT_PROXY_CHECK_DOP = 16
        private const val MIN_PROXY_CHECK_DOP = 4
        private const val MAX_PROXY_CHECK_DOP = 64
    }
}
