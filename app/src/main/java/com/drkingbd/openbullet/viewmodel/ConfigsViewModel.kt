package com.drkingbd.openbullet.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.drkingbd.openbullet.data.OpenBulletRepository
import com.drkingbd.openbullet.di.DispatcherProvider
import com.drkingbd.openbullet.domain.usecase.DebugConfigScriptUseCase
import com.drkingbd.openbullet.domain.usecase.ExportFormatterUseCase
import com.drkingbd.openbullet.domain.usecase.ImportConfigsUseCase
import com.drkingbd.openbullet.model.ConfigBlock
import com.drkingbd.openbullet.model.ConfigEditorState
import com.drkingbd.openbullet.model.ConfigEditorSubTab
import com.drkingbd.openbullet.model.ConfigItem
import com.drkingbd.openbullet.model.ConfigsUiState
import com.drkingbd.openbullet.model.ProxyItem
import com.drkingbd.openbullet.model.ProxyStatus
import com.drkingbd.openbullet.network.ConfigExportFormat
import com.drkingbd.openbullet.network.ConfigTemplates
import com.drkingbd.openbullet.network.LoliScriptParser
import com.drkingbd.openbullet.util.DateTimeFormats
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ConfigsViewModel(
    private val repository: OpenBulletRepository,
    private val exportFormatterUseCase: ExportFormatterUseCase,
    private val dispatchers: DispatcherProvider,
    private val importConfigsUseCase: ImportConfigsUseCase = ImportConfigsUseCase(repository),
    private val debugConfigScriptUseCase: DebugConfigScriptUseCase = DebugConfigScriptUseCase(dispatchers),
    private val savedStateHandle: SavedStateHandle = SavedStateHandle()
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ConfigsUiState(
            searchQuery = savedStateHandle.get<String>(KEY_SEARCH_QUERY).orEmpty(),
            categoryFilter = savedStateHandle.get<String>(KEY_CATEGORY_FILTER),
            editor = restoreEditorFromSavedState()
        )
    )
    val uiState: StateFlow<ConfigsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private var currentProxies: List<ProxyItem> = emptyList()
    private var requestTimeoutSec: Int = 10

    init {
        viewModelScope.launch {
            combine(
                repository.configsFlow,
                repository.proxiesFlow,
                repository.settingsFlow
            ) { configs, proxies, settings ->
                Triple(configs, proxies, settings)
            }.collect { (configs, proxies, settings) ->
                currentProxies = proxies
                val usable = proxies.count {
                    it.status == ProxyStatus.AVAILABLE || it.status == ProxyStatus.UNTESTED
                }
                if (settings != null) {
                    requestTimeoutSec = settings.requestTimeoutSec
                }
                _uiState.update { current ->
                    val updatedPreviewId = current.selectedPreviewId?.takeIf { id ->
                        configs.any { it.id == id }
                    } ?: configs.firstOrNull()?.id
                    current.copy(
                        configs = configs,
                        selectedPreviewId = updatedPreviewId,
                        usableProxyCount = usable,
                        activeRunnerConfigId = if (settings != null) {
                            settings.selectedConfigId
                        } else {
                            current.activeRunnerConfigId
                        }
                    ).withDerivedConfigs(configs = configs)
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        savedStateHandle[KEY_SEARCH_QUERY] = query
        _uiState.update { it.withDerivedConfigs(searchQuery = query) }
    }

    fun setCategoryFilter(category: String?) {
        savedStateHandle[KEY_CATEGORY_FILTER] = category
        _uiState.update { it.withDerivedConfigs(categoryFilter = category, updateCategoryFilter = true) }
    }

    fun selectPreview(id: String) {
        _uiState.update { it.copy(selectedPreviewId = id) }
    }

    private fun ConfigsUiState.withDerivedConfigs(
        configs: List<ConfigItem> = this.configs,
        searchQuery: String = this.searchQuery,
        categoryFilter: String? = this.categoryFilter,
        updateCategoryFilter: Boolean = false
    ): ConfigsUiState {
        val resolvedCategory = if (updateCategoryFilter) categoryFilter else this.categoryFilter
        val categories = configs.map { it.category }.filter { it.isNotBlank() }.distinct().sorted()
        val q = searchQuery.trim()
        val filtered = configs.filter { cfg ->
            val matchCat = resolvedCategory == null || cfg.category.equals(resolvedCategory, ignoreCase = true)
            val matchQuery = q.isEmpty() ||
                cfg.name.contains(q, ignoreCase = true) ||
                cfg.author.contains(q, ignoreCase = true) ||
                cfg.category.contains(q, ignoreCase = true)
            matchCat && matchQuery
        }
        return copy(
            configs = configs,
            filteredConfigs = filtered,
            availableCategories = categories,
            searchQuery = searchQuery,
            categoryFilter = resolvedCategory
        )
    }

    fun useInRunner(config: ConfigItem) {
        _uiState.update { it.copy(activeRunnerConfigId = config.id) }
        val suggestedDoP = config.suggestedBots.coerceIn(1, 200)
        viewModelScope.launch {
            repository.saveSettings {
                it.copy(
                    selectedConfigId = config.id,
                    botsCount = suggestedDoP
                )
            }
        }
        _events.tryEmit(
            UiEvent.ShowSnackbar("Loaded '${config.name}' (v${config.version}, DoP=$suggestedDoP) into Runner")
        )
    }

    fun addConfig(
        name: String,
        author: String,
        category: String,
        wordlistType: String,
        needsProxies: Boolean,
        scriptPreview: String
    ) {
        val cleanName = name.trim().ifEmpty { "Untitled Config" }
        val config = ConfigItem(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            author = author.trim().ifEmpty { "LocalUser" },
            category = category.trim().ifEmpty { "Default" },
            wordlistType = wordlistType.trim().ifEmpty { "Default" },
            needsProxies = needsProxies,
            lastModified = DateTimeFormats.formatDateNow(),
            scriptPreview = scriptPreview.ifBlank { ConfigTemplates.presets.first().script }
        )
        viewModelScope.launch { repository.saveConfig(config) }
        _uiState.update { it.copy(selectedPreviewId = config.id) }
        _events.tryEmit(UiEvent.ShowSnackbar("Saved config '$cleanName'"))
    }

    fun duplicateConfig(config: ConfigItem) {
        val copy = config.copy(
            id = UUID.randomUUID().toString(),
            name = "${config.name} (Copy)",
            lastModified = DateTimeFormats.formatDateNow()
        )
        viewModelScope.launch { repository.saveConfig(copy) }
        _uiState.update { it.copy(selectedPreviewId = copy.id) }
        _events.tryEmit(UiEvent.ShowSnackbar("Duplicated '${config.name}'"))
    }

    fun deleteConfig(id: String) {
        viewModelScope.launch {
            repository.deleteConfig(id)
            if (_uiState.value.activeRunnerConfigId == id) {
                repository.saveSettings { it.copy(selectedConfigId = null) }
            }
        }
    }

    fun importConfigPayload(
        rawText: String,
        fallbackName: String = "Imported Config",
        openInEditorAfterImport: Boolean = false
    ) {
        viewModelScope.launch {
            val parsedList = importConfigsUseCase(rawPayload = rawText, fallbackName = fallbackName)
            if (parsedList.isEmpty()) {
                _events.tryEmit(UiEvent.ShowSnackbar("Nothing to import: empty or invalid payload"))
                return@launch
            }
            val firstCfg = parsedList.first()
            val nextEditor = if (openInEditorAfterImport) {
                ConfigEditorHelper.createInitialState(firstCfg)
            } else {
                _uiState.value.editor
            }
            if (openInEditorAfterImport) {
                persistEditorDraft(nextEditor)
            }
            _uiState.update { current ->
                current.copy(
                    selectedPreviewId = firstCfg.id,
                    editor = nextEditor
                )
            }
            _events.tryEmit(UiEvent.ShowSnackbar("Imported ${parsedList.size} config(s) (${firstCfg.name})"))
        }
    }

    fun importConfigFromUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        val fallbackName = trimmed.substringAfterLast('/').ifBlank { "Remote Config" }
        viewModelScope.launch {
            _uiState.update { it.copy(isImportingFromUrl = true) }
            _events.tryEmit(UiEvent.ShowSnackbar("Fetching config from URL..."))
            repository.fetchRemoteText(trimmed)
                .onSuccess { text ->
                    _uiState.update { it.copy(isImportingFromUrl = false) }
                    importConfigPayload(text, fallbackName = fallbackName, openInEditorAfterImport = false)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isImportingFromUrl = false) }
                    _events.tryEmit(
                        UiEvent.ShowSnackbar("Config fetch failed: ${err.message ?: "Network error"}")
                    )
                }
        }
    }

    fun exportSingleConfig(config: ConfigItem, format: ConfigExportFormat) {
        val content = exportFormatterUseCase.formatConfig(config, format)
        val safeFileName = config.name.trim().ifEmpty { "config" }
            .replace(Regex("""[^a-zA-Z0-9._-]"""), "_") + ".${format.extension}"
        val mime = if (format == ConfigExportFormat.JSON) "application/json" else "text/plain"
        _events.tryEmit(
            UiEvent.ShareFile(
                fileName = safeFileName,
                content = content,
                mimeType = mime,
                alsoCopyToClipboard = true
            )
        )
        _events.tryEmit(UiEvent.ShowSnackbar("Exported & copied $safeFileName"))
    }

    fun exportAllConfigsJson() {
        val all = _uiState.value.configs
        if (all.isEmpty()) {
            _events.tryEmit(UiEvent.ShowSnackbar("No configs to export"))
            return
        }
        val content = exportFormatterUseCase.formatConfigListJson(all)
        _events.tryEmit(
            UiEvent.ShareFile(
                fileName = "openbullet_configs_backup.json",
                content = content,
                mimeType = "application/json",
                alsoCopyToClipboard = true
            )
        )
        _events.tryEmit(UiEvent.ShowSnackbar("Exported ${all.size} configs (.json)"))
    }

    // --- Config Editor / Maker ---
    private fun updateEditorState(transform: (ConfigEditorState) -> ConfigEditorState) {
        _uiState.update { current ->
            val ed = current.editor ?: return@update current
            val next = transform(ed)
            persistEditorDraft(next)
            current.copy(editor = next)
        }
    }

    fun openEditor(existing: ConfigItem? = null) {
        val next = ConfigEditorHelper.createInitialState(existing)
        persistEditorDraft(next)
        _uiState.update { it.copy(editor = next) }
    }

    fun closeEditor() {
        persistEditorDraft(null)
        _uiState.update { it.copy(editor = null) }
    }

    fun applyPresetToEditor(preset: ConfigTemplates.TemplatePreset) {
        updateEditorState { ed ->
            ConfigEditorHelper.applyPreset(ed, preset).copy(hasUnsavedChanges = true)
        }
        _events.tryEmit(UiEvent.ShowSnackbar("Loaded template: ${preset.title}"))
    }

    fun updateEditorMetadata(
        name: String? = null,
        author: String? = null,
        category: String? = null,
        wordlistType: String? = null,
        needsProxies: Boolean? = null,
        version: String? = null,
        description: String? = null
    ) {
        updateEditorState { ed ->
            ed.copy(
                name = name ?: ed.name,
                author = author ?: ed.author,
                category = category ?: ed.category,
                wordlistType = wordlistType ?: ed.wordlistType,
                needsProxies = needsProxies ?: ed.needsProxies,
                version = version ?: ed.version,
                description = description ?: ed.description,
                hasUnsavedChanges = true
            )
        }
    }

    fun updateEditorExecutionSettings(
        suggestedBots: Int? = null,
        maxRetries: Int? = null,
        timeoutSec: Int? = null,
        customUserAgent: String? = null,
        maxProxyUses: Int? = null
    ) {
        updateEditorState { ed ->
            ed.copy(
                suggestedBots = (suggestedBots ?: ed.suggestedBots).coerceIn(1, 200),
                maxRetries = (maxRetries ?: ed.maxRetries).coerceIn(0, 15),
                timeoutSec = (timeoutSec ?: ed.timeoutSec).coerceIn(1, 120),
                customUserAgent = customUserAgent ?: ed.customUserAgent,
                maxProxyUses = (maxProxyUses ?: ed.maxProxyUses).coerceAtLeast(0),
                hasUnsavedChanges = true
            )
        }
    }

    fun selectEditorSubTab(subTab: ConfigEditorSubTab) {
        updateEditorState { ed ->
            ConfigEditorHelper.switchSubTab(ed, subTab)
        }
    }

    fun updateEditorRawScript(script: String) {
        updateEditorState { ed ->
            ed.copy(rawScript = script, hasUnsavedChanges = true)
        }
    }

    fun addBlockToEditor(kind: String) {
        updateEditorState { ed ->
            val newBlock = ConfigEditorHelper.createDefaultBlock(kind)
            ed.copy(blocks = ed.blocks + newBlock, hasUnsavedChanges = true)
        }
    }

    fun updateBlockInEditor(index: Int, updated: ConfigBlock) {
        updateEditorState { ed ->
            if (index !in ed.blocks.indices) return@updateEditorState ed
            val nextBlocks = ed.blocks.toMutableList().apply { set(index, updated) }
            ed.copy(blocks = nextBlocks, hasUnsavedChanges = true)
        }
    }

    fun moveBlockInEditor(fromIndex: Int, toIndex: Int) {
        updateEditorState { ed ->
            if (fromIndex !in ed.blocks.indices || toIndex !in ed.blocks.indices) return@updateEditorState ed
            val list = ed.blocks.toMutableList()
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            ed.copy(blocks = list, hasUnsavedChanges = true)
        }
    }

    fun deleteBlockFromEditor(index: Int) {
        updateEditorState { ed ->
            if (index !in ed.blocks.indices) return@updateEditorState ed
            val list = ed.blocks.toMutableList().apply { removeAt(index) }
            ed.copy(blocks = list, hasUnsavedChanges = true)
        }
    }

    fun updateEditorDebugInputs(testData: String? = null, useProxy: Boolean? = null) {
        updateEditorState { ed ->
            ed.copy(
                testDataInput = testData ?: ed.testDataInput,
                debugUseProxy = useProxy ?: ed.debugUseProxy
            )
        }
    }

    fun runConfigDebug() {
        val ed = _uiState.value.editor ?: return
        val synced = ConfigEditorHelper.switchSubTab(ed, ConfigEditorSubTab.DEBUGGER)
        val scriptText = ConfigEditorHelper.syncScriptForSave(ed)

        _uiState.update {
            it.copy(editor = synced.copy(isDebugging = true, debugResult = null))
        }

        viewModelScope.launch {
            val effectiveTimeout = if (ed.timeoutSec > 0) ed.timeoutSec else requestTimeoutSec
            val result = debugConfigScriptUseCase(
                rawTestInput = ed.testDataInput,
                scriptText = scriptText,
                timeoutSec = effectiveTimeout,
                useProxy = ed.debugUseProxy,
                availableProxies = currentProxies,
                customUserAgent = ed.customUserAgent
            )
            _uiState.update { cur ->
                val curEd = cur.editor ?: return@update cur
                cur.copy(editor = curEd.copy(isDebugging = false, debugResult = result))
            }
        }
    }

    fun exportActiveEditorLoli() {
        val ed = _uiState.value.editor ?: return
        val finalScript = ConfigEditorHelper.syncScriptForSave(ed)
        val cleanName = ed.name.trim().ifEmpty { "Untitled_Config" }
        val tempConfig = ConfigItem(
            id = ed.configId,
            name = cleanName,
            author = ed.author.trim().ifEmpty { "LocalUser" },
            category = ed.category.trim().ifEmpty { "Default" },
            wordlistType = ed.wordlistType.trim().ifEmpty { "Default" },
            needsProxies = ed.needsProxies,
            lastModified = DateTimeFormats.formatDateNow(),
            scriptPreview = finalScript,
            version = ed.version.trim().ifEmpty { "1.0.0" },
            description = ed.description.trim(),
            suggestedBots = ed.suggestedBots.coerceIn(1, 200),
            maxRetries = ed.maxRetries.coerceIn(0, 15),
            timeoutSec = ed.timeoutSec.coerceIn(1, 120),
            customUserAgent = ed.customUserAgent.trim(),
            maxProxyUses = ed.maxProxyUses.coerceAtLeast(0)
        )
        exportSingleConfig(tempConfig, ConfigExportFormat.LOLI)
    }

    fun saveEditedConfig(loadInRunner: Boolean): Boolean {
        val ed = _uiState.value.editor ?: return false
        val finalScript = ConfigEditorHelper.syncScriptForSave(ed)
        val cleanName = ed.name.trim().ifEmpty { "Untitled Config" }
        val config = ConfigItem(
            id = ed.configId,
            name = cleanName,
            author = ed.author.trim().ifEmpty { "LocalUser" },
            category = ed.category.trim().ifEmpty { "Default" },
            wordlistType = ed.wordlistType.trim().ifEmpty { "Default" },
            needsProxies = ed.needsProxies,
            lastModified = DateTimeFormats.formatDateNow(),
            scriptPreview = finalScript,
            version = ed.version.trim().ifEmpty { "1.0.0" },
            description = ed.description.trim(),
            suggestedBots = ed.suggestedBots.coerceIn(1, 200),
            maxRetries = ed.maxRetries.coerceIn(0, 15),
            timeoutSec = ed.timeoutSec.coerceIn(1, 120),
            customUserAgent = ed.customUserAgent.trim(),
            maxProxyUses = ed.maxProxyUses.coerceAtLeast(0)
        )

        viewModelScope.launch {
            repository.saveConfig(config)
            if (loadInRunner) {
                repository.saveSettings {
                    it.copy(
                        selectedConfigId = config.id,
                        botsCount = config.suggestedBots.coerceIn(1, 200)
                    )
                }
            }
        }

        persistEditorDraft(null)
        _uiState.update { current ->
            current.copy(
                selectedPreviewId = config.id,
                activeRunnerConfigId = if (loadInRunner) config.id else current.activeRunnerConfigId,
                editor = null
            )
        }
        _events.tryEmit(
            UiEvent.ShowSnackbar(
                if (loadInRunner) "Saved & loaded '$cleanName' (DoP=${config.suggestedBots})" else "Saved config '$cleanName'"
            )
        )
        return loadInRunner
    }

    private fun persistEditorDraft(editor: ConfigEditorState?) {
        if (editor == null) {
            savedStateHandle[KEY_EDITOR_OPEN] = false
            savedStateHandle.remove<String>(KEY_EDITOR_SCRIPT)
            return
        }
        val syncedScript = ConfigEditorHelper.syncScriptForSave(editor)
        if (syncedScript.length > MAX_SAVED_DRAFT_SCRIPT_CHARS) return
        savedStateHandle[KEY_EDITOR_OPEN] = true
        savedStateHandle[KEY_EDITOR_ID] = editor.configId
        savedStateHandle[KEY_EDITOR_IS_NEW] = editor.isNew
        savedStateHandle[KEY_EDITOR_NAME] = editor.name
        savedStateHandle[KEY_EDITOR_AUTHOR] = editor.author
        savedStateHandle[KEY_EDITOR_CATEGORY] = editor.category
        savedStateHandle[KEY_EDITOR_VERSION] = editor.version
        savedStateHandle[KEY_EDITOR_DESC] = editor.description.take(2000)
        savedStateHandle[KEY_EDITOR_WORDLIST_TYPE] = editor.wordlistType
        savedStateHandle[KEY_EDITOR_NEEDS_PROXIES] = editor.needsProxies
        savedStateHandle[KEY_EDITOR_SUGGESTED_BOTS] = editor.suggestedBots
        savedStateHandle[KEY_EDITOR_MAX_RETRIES] = editor.maxRetries
        savedStateHandle[KEY_EDITOR_TIMEOUT_SEC] = editor.timeoutSec
        savedStateHandle[KEY_EDITOR_CUSTOM_UA] = editor.customUserAgent
        savedStateHandle[KEY_EDITOR_MAX_PROXY_USES] = editor.maxProxyUses
        savedStateHandle[KEY_EDITOR_SUB_TAB] = editor.activeSubTab.name
        savedStateHandle[KEY_EDITOR_SCRIPT] = syncedScript
        savedStateHandle[KEY_EDITOR_TEST_DATA] = editor.testDataInput
        savedStateHandle[KEY_EDITOR_DEBUG_PROXY] = editor.debugUseProxy
        savedStateHandle[KEY_EDITOR_UNSAVED] = editor.hasUnsavedChanges
    }

    private fun restoreEditorFromSavedState(): ConfigEditorState? {
        if (savedStateHandle.get<Boolean>(KEY_EDITOR_OPEN) != true) return null
        val configId = savedStateHandle.get<String>(KEY_EDITOR_ID) ?: return null
        val rawScript = savedStateHandle.get<String>(KEY_EDITOR_SCRIPT).orEmpty()
        val subTab = savedStateHandle.get<String>(KEY_EDITOR_SUB_TAB)
            ?.let { runCatching { ConfigEditorSubTab.valueOf(it) }.getOrNull() }
            ?: ConfigEditorSubTab.STACKER
        return ConfigEditorState(
            configId = configId,
            isNew = savedStateHandle.get<Boolean>(KEY_EDITOR_IS_NEW) ?: true,
            name = savedStateHandle.get<String>(KEY_EDITOR_NAME).orEmpty(),
            author = savedStateHandle.get<String>(KEY_EDITOR_AUTHOR) ?: "LocalUser",
            category = savedStateHandle.get<String>(KEY_EDITOR_CATEGORY) ?: "Default",
            version = savedStateHandle.get<String>(KEY_EDITOR_VERSION) ?: "1.0.0",
            description = savedStateHandle.get<String>(KEY_EDITOR_DESC).orEmpty(),
            wordlistType = savedStateHandle.get<String>(KEY_EDITOR_WORDLIST_TYPE) ?: "Mail:Pass",
            needsProxies = savedStateHandle.get<Boolean>(KEY_EDITOR_NEEDS_PROXIES) ?: true,
            suggestedBots = (savedStateHandle.get<Int>(KEY_EDITOR_SUGGESTED_BOTS) ?: 8).coerceIn(1, 200),
            maxRetries = (savedStateHandle.get<Int>(KEY_EDITOR_MAX_RETRIES) ?: 3).coerceIn(0, 15),
            timeoutSec = (savedStateHandle.get<Int>(KEY_EDITOR_TIMEOUT_SEC) ?: 10).coerceIn(1, 120),
            customUserAgent = savedStateHandle.get<String>(KEY_EDITOR_CUSTOM_UA).orEmpty(),
            maxProxyUses = (savedStateHandle.get<Int>(KEY_EDITOR_MAX_PROXY_USES) ?: 0).coerceAtLeast(0),
            activeSubTab = subTab,
            blocks = LoliScriptParser.parseToBlocks(rawScript),
            rawScript = rawScript,
            testDataInput = savedStateHandle.get<String>(KEY_EDITOR_TEST_DATA) ?: "alice@example.com:secret123",
            debugUseProxy = savedStateHandle.get<Boolean>(KEY_EDITOR_DEBUG_PROXY) ?: false,
            hasUnsavedChanges = savedStateHandle.get<Boolean>(KEY_EDITOR_UNSAVED) ?: false
        )
    }

    companion object {
        private const val MAX_SAVED_DRAFT_SCRIPT_CHARS = 100_000
        private const val KEY_SEARCH_QUERY = "configs_search_query"
        private const val KEY_CATEGORY_FILTER = "configs_category_filter"
        private const val KEY_EDITOR_OPEN = "configs_editor_open"
        private const val KEY_EDITOR_ID = "configs_editor_id"
        private const val KEY_EDITOR_IS_NEW = "configs_editor_is_new"
        private const val KEY_EDITOR_NAME = "configs_editor_name"
        private const val KEY_EDITOR_AUTHOR = "configs_editor_author"
        private const val KEY_EDITOR_CATEGORY = "configs_editor_category"
        private const val KEY_EDITOR_VERSION = "configs_editor_version"
        private const val KEY_EDITOR_DESC = "configs_editor_desc"
        private const val KEY_EDITOR_WORDLIST_TYPE = "configs_editor_wordlist_type"
        private const val KEY_EDITOR_NEEDS_PROXIES = "configs_editor_needs_proxies"
        private const val KEY_EDITOR_SUGGESTED_BOTS = "configs_editor_suggested_bots"
        private const val KEY_EDITOR_MAX_RETRIES = "configs_editor_max_retries"
        private const val KEY_EDITOR_TIMEOUT_SEC = "configs_editor_timeout_sec"
        private const val KEY_EDITOR_CUSTOM_UA = "configs_editor_custom_ua"
        private const val KEY_EDITOR_MAX_PROXY_USES = "configs_editor_max_proxy_uses"
        private const val KEY_EDITOR_SUB_TAB = "configs_editor_sub_tab"
        private const val KEY_EDITOR_SCRIPT = "configs_editor_script"
        private const val KEY_EDITOR_TEST_DATA = "configs_editor_test_data"
        private const val KEY_EDITOR_DEBUG_PROXY = "configs_editor_debug_proxy"
        private const val KEY_EDITOR_UNSAVED = "configs_editor_unsaved"
    }
}
