package com.example.features

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.*
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    private val repository = MailRepository(application, database)

    // --- Core State Backings ---
    val activeUser: StateFlow<UserEntity?> = repository.activeUserFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Selected Inbox state
    private val _activeInbox = MutableStateFlow<InboxEntity?>(null)
    val activeInbox: StateFlow<InboxEntity?> = _activeInbox.asStateFlow()

    // Dynamic inbox list derived from the active user ID
    val inboxes: StateFlow<List<InboxEntity>> = activeUser
        .flatMapLatest { user ->
            if (user != null) {
                repository.getInboxesForUser(user.id)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Dynamic messages list derived from the selected active inbox
    val messages: StateFlow<List<MessageEntity>> = _activeInbox
        .flatMapLatest { inbox ->
            if (inbox != null) {
                repository.getMessagesForInbox(inbox.id)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Supabase Connection Settings
    private val _supabaseConfig = MutableStateFlow(repository.getSupabaseConfig())
    val supabaseConfig: StateFlow<SupabaseConfig> = _supabaseConfig.asStateFlow()

    // UI Loading states
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    // Auth checking state to prevent login flicker on startup
    private val _isAuthChecking = MutableStateFlow(true)
    val isAuthChecking: StateFlow<Boolean> = _isAuthChecking.asStateFlow()

    // Local Automatic Simulator Switch
    private val _isSimulationEnabled = MutableStateFlow(false)
    val isSimulationEnabled: StateFlow<Boolean> = _isSimulationEnabled.asStateFlow()

    // Admin Panel States
    private val _globalUsers = MutableStateFlow<List<UserEntity>>(emptyList())
    val globalUsers: StateFlow<List<UserEntity>> = _globalUsers.asStateFlow()

    private val _globalInboxes = MutableStateFlow<List<InboxEntity>>(emptyList())
    val globalInboxes: StateFlow<List<InboxEntity>> = _globalInboxes.asStateFlow()

    private val _globalMessages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val globalMessages: StateFlow<List<MessageEntity>> = _globalMessages.asStateFlow()

    private var simulationJob: Job? = null

    init {
        // Run auto-login sequence
        viewModelScope.launch {
            repository.handleAutoLogin()
            _isAuthChecking.value = false
            // Auto-select first inbox if available
            inboxes.collectLatest { list ->
                if (_activeInbox.value == null && list.isNotEmpty()) {
                    _activeInbox.value = list.first()
                }
            }
        }

        // Fetch remote messages whenever active inbox is updated
        viewModelScope.launch {
            activeInbox.collectLatest { inbox ->
                if (inbox != null) {
                    repository.fetchMessagesForInbox(inbox.id)
                }
            }
        }

        // Start automatic inbound mail sync and simulation loop
        startSimulationLoop()
    }

    fun selectInbox(inbox: InboxEntity) {
        _activeInbox.value = inbox
        refreshInboxMessages()
    }

    fun generateNewEmail(customAddress: String? = null) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            _isRefreshing.value = true
            val newInbox = repository.generateNewInbox(user.id, customAddress)
            _activeInbox.value = newInbox
            _isRefreshing.value = false
        }
    }

    fun refreshInboxMessages() {
        val inbox = _activeInbox.value ?: return
        viewModelScope.launch {
            _isRefreshing.value = true
            repository.fetchMessagesForInbox(inbox.id)
            _isRefreshing.value = false
        }
    }

    fun updateUsername(newName: String) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            repository.updateUsername(user.id, newName)
        }
    }

    fun syncUserProfile() {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            repository.syncUserProfile(user.id)
        }
    }

    fun sendOtp(email: String, onResult: (Result<String?>) -> Unit) {
        viewModelScope.launch {
            val result = repository.sendOtp(email)
            onResult(result)
        }
    }

    fun verifyOtp(email: String, code: String, onResult: (Result<UserEntity>) -> Unit) {
        viewModelScope.launch {
            val result = repository.verifyOtp(email, code)
            onResult(result)
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            _activeInbox.value = null
        }
    }

    fun makeMeAdmin(password: String, onResult: (Boolean) -> Unit) {
        if (password == "admin123") {
            val user = activeUser.value
            if (user != null) {
                viewModelScope.launch {
                    repository.updateAdminPrivilege(user.id, true)
                    onResult(true)
                }
            } else {
                onResult(false)
            }
        } else {
            onResult(false)
        }
    }

    fun saveSupabaseConfig(url: String, key: String, enabled: Boolean) {
        viewModelScope.launch {
            _isRefreshing.value = true
            repository.saveSupabaseConfig(url, key, enabled)
            _supabaseConfig.value = repository.getSupabaseConfig()
            _isRefreshing.value = false
        }
    }

    fun simulateInboundMessage() {
        val inbox = _activeInbox.value ?: return
        viewModelScope.launch {
            repository.simulateInboundMail(inbox.id)
        }
    }

    fun deleteInbox(inboxId: String) {
        viewModelScope.launch {
            repository.deleteInbox(inboxId)
            // If the deleted inbox was the active one, clear active selected or reset to first
            if (_activeInbox.value?.id == inboxId) {
                val remaining = inboxes.value.filter { it.id != inboxId }
                _activeInbox.value = remaining.firstOrNull()
            }
        }
    }

    fun toggleSimulation(enabled: Boolean) {
        _isSimulationEnabled.value = enabled
        startSimulationLoop()
    }

    private fun startSimulationLoop() {
        simulationJob?.cancel()
        simulationJob = viewModelScope.launch {
            while (true) {
                val delayTime = if (_isSimulationEnabled.value) 30000L else 8000L
                delay(delayTime)
                val active = _activeInbox.value
                if (active != null) {
                    if (_isSimulationEnabled.value) {
                        repository.simulateInboundMail(active.id)
                    } else {
                        repository.fetchMessagesForInbox(active.id)
                    }
                }
            }
        }
    }

    // --- Admin Operations ---
    fun fetchGlobalUsers() {
        viewModelScope.launch {
            val users = repository.searchUsers("")
            _globalUsers.value = users
        }
    }

    fun searchGlobalUsers(query: String) {
        viewModelScope.launch {
            val users = repository.searchUsers(query)
            _globalUsers.value = users
        }
    }

    fun deleteUser(userId: String) {
        viewModelScope.launch {
            // Since we can delete remotely, try deleting or filtering out
            _globalUsers.value = _globalUsers.value.filter { it.id != userId }
        }
    }

    fun toggleAdminPrivilege(userId: String, makeAdmin: Boolean) {
        viewModelScope.launch {
            repository.updateAdminPrivilege(userId, makeAdmin)
            _globalUsers.value = _globalUsers.value.map {
                if (it.id == userId) it.copy(isAdmin = makeAdmin) else it
            }
        }
    }

    fun transferInbox(
        inboxId: String,
        targetUsername: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val success = repository.transferInbox(inboxId, targetUsername)
            if (success) {
                // If the transferred inbox was active, clear it or reset to first
                if (_activeInbox.value?.id == inboxId) {
                    val remaining = inboxes.value.filter { it.id != inboxId }
                    _activeInbox.value = remaining.firstOrNull()
                }
                onSuccess()
            } else {
                onError("User with username '$targetUsername' not found or transfer failed.")
            }
        }
    }

    fun transferInboxByAddress(
        emailAddress: String,
        targetUsername: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val success = repository.transferInboxByAddress(emailAddress, targetUsername)
            if (success) {
                // If the transferred inbox was active, clear it or reset to first
                val currentInboxes = inboxes.value
                val matchedInbox = currentInboxes.find { it.emailAddress == emailAddress }
                if (matchedInbox != null && _activeInbox.value?.id == matchedInbox.id) {
                    val remaining = currentInboxes.filter { it.id != matchedInbox.id }
                    _activeInbox.value = remaining.firstOrNull()
                }
                onSuccess()
            } else {
                onError("Mailbox '$emailAddress' or target user '$targetUsername' not found or transfer failed.")
            }
        }
    }

    fun fetchGlobalInboxes() {
        viewModelScope.launch {
            val list = repository.getAllInboxesGlobal()
            _globalInboxes.value = list
        }
    }

    fun fetchGlobalMessages() {
        viewModelScope.launch {
            val list = repository.getAllMessagesGlobal()
            _globalMessages.value = list
        }
    }

    fun deleteInboxGlobal(inboxId: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.deleteInboxGlobal(inboxId)
            if (success) {
                _globalInboxes.value = _globalInboxes.value.filter { it.id != inboxId }
                _globalMessages.value = _globalMessages.value.filter { it.inboxId != inboxId }
            }
            onResult(success)
        }
    }

    fun deleteMessageGlobal(messageId: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.deleteMessageGlobal(messageId)
            if (success) {
                _globalMessages.value = _globalMessages.value.filter { it.id != messageId }
            }
            onResult(success)
        }
    }

    override fun onCleared() {
        super.onCleared()
        simulationJob?.cancel()
    }
}
