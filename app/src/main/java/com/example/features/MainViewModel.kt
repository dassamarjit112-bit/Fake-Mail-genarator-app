package com.example.features

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.*
import kotlinx.coroutines.Delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.async

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    private val repository = MailRepository(application, database)

    // --- Core State Backings ---
    val activeUser: StateFlow<UserEntity?> = repository.activeUserFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Selected Inbox state
    private val _activeInbox = MutableStateFlow<InboxEntity?>(null)
    val activeInbox: StateFlow<InboxEntity?> = _activeInbox.asStateFlow()

    // Navigation Tab state
    private val _currentTabIndex = MutableStateFlow(0)
    val currentTabIndex: StateFlow<Int> = _currentTabIndex.asStateFlow()

    fun setCurrentTabIndex(index: Int) {
        _currentTabIndex.value = index
    }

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

    // Total messages count for active user's inboxes
    val totalMessagesCount: StateFlow<Int> = combine(inboxes, repository.getAllMessagesFlow()) { userInboxes, allMsgs ->
        val inboxIds = userInboxes.map { it.id }.toSet()
        allMsgs.count { it.inboxId in inboxIds }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val allMessagesList: StateFlow<List<MessageEntity>> = repository.getAllMessagesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Support messages state for active user
    val supportMessages: StateFlow<List<SupportMessageEntity>> = activeUser
        .flatMapLatest { user ->
            if (user != null) {
                repository.getSupportMessagesForUser(user.id)
            } else {
                flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Support messages state for Admin Panel
    val allSupportMessagesForAdmin: StateFlow<List<SupportMessageEntity>> = repository.getAllSupportMessages()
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

    // Real-time network connectivity state
    private val _isOnline = MutableStateFlow(com.example.core.utils.NetworkUtils.isNetworkAvailable(application))
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    // --- Dynamic Dark Mode State ---
    private val prefs = application.getSharedPreferences("temp_mail_prefs", Context.MODE_PRIVATE)
    private val _isDarkMode = MutableStateFlow(prefs.getBoolean("dark_mode", true)) // Default to beautiful premium dark mode
    val isDarkMode: StateFlow<Boolean> = _isDarkMode.asStateFlow()

    fun toggleDarkMode() {
        val next = !_isDarkMode.value
        prefs.edit().putBoolean("dark_mode", next).apply()
        _isDarkMode.value = next
    }

    // Admin Panel States
    private val _globalUsers = MutableStateFlow<List<UserEntity>>(emptyList())
    val globalUsers: StateFlow<List<UserEntity>> = _globalUsers.asStateFlow()

    private val _globalInboxes = MutableStateFlow<List<InboxEntity>>(emptyList())
    val globalInboxes: StateFlow<List<InboxEntity>> = _globalInboxes.asStateFlow()

    private val _globalMessages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val globalMessages: StateFlow<List<MessageEntity>> = _globalMessages.asStateFlow()

    private var pollingJob: Job? = null
    private var handledNotificationInboxId: String? = null

    init {
        // Register network connectivity listener
        val connectivityManager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        if (connectivityManager != null) {
            val request = android.net.NetworkRequest.Builder()
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            try {
                connectivityManager.registerNetworkCallback(request, object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        _isOnline.value = true
                    }
                    override fun onLost(network: android.net.Network) {
                        _isOnline.value = false
                    }
                })
            } catch (e: Exception) {
                _isOnline.value = com.example.core.utils.NetworkUtils.isNetworkAvailable(application)
            }
        }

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
                if (inbox != null && _isOnline.value) {
                    repository.fetchMessagesForInbox(inbox.id)
                }
            }
        }

        // Fetch remote inboxes whenever active user is updated (auto-login, login, or registration)
        viewModelScope.launch {
            activeUser.collectLatest { user ->
                if (user != null && _isOnline.value) {
                    repository.fetchInboxes(user.id)
                    if (user.isAdmin) {
                        repository.fetchAllSupportMessages()
                    } else {
                        repository.fetchSupportMessages(user.id)
                    }
                }
            }
        }

        // Start automatic inbound mail sync and keep-alive polling loop
        startBackgroundPollingLoop()
    }

    fun handleNotificationIntent(inboxId: String) {
        if (handledNotificationInboxId == inboxId) return
        handledNotificationInboxId = inboxId
        viewModelScope.launch {
            // Wait up to 5 seconds for inboxes to load
            for (i in 1..50) {
                val target = inboxes.value.find { it.id == inboxId }
                if (target != null) {
                    selectInbox(target)
                    setCurrentTabIndex(1) // Open Messages tab
                    break
                }
                delay(100)
            }
        }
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
        val user = activeUser.value
        val inbox = _activeInbox.value
        viewModelScope.launch {
            _isRefreshing.value = true
            if (_isOnline.value) {
                val d1 = async {
                    if (user != null) {
                        repository.fetchInboxes(user.id)
                    }
                }
                val d2 = async {
                    if (inbox != null) {
                        repository.fetchMessagesForInbox(inbox.id)
                    }
                }
                d1.await()
                d2.await()
            }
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

    fun verifyOtpForReset(email: String, code: String, onResult: (Result<Boolean>) -> Unit) {
        viewModelScope.launch {
            val result = repository.verifyOtpForReset(email, code)
            onResult(result)
        }
    }

    fun registerUser(
        email: String,
        username: String,
        password: String,
        otpCode: String,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.registerUser(email, username, password, otpCode)
            onResult(result)
        }
    }

    fun loginWithPassword(
        identifier: String,
        password: String,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.loginWithPassword(identifier, password)
            onResult(result)
        }
    }

    fun loginWithGoogleIdToken(
        idToken: String,
        isRegisterOnly: Boolean,
        isLoginOnly: Boolean,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.loginWithGoogleIdToken(idToken, isRegisterOnly, isLoginOnly)
            if (result.isSuccess) {
                syncUserProfile()
            }
            onResult(result)
        }
    }

    fun loginWithClerk(
        clerkUser: com.clerk.user.User,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.loginWithClerk(clerkUser)
            if (result.isSuccess) {
                syncUserProfile()
            }
            onResult(result)
        }
    }

    var oauthIsRegister: Boolean = false
        private set

    fun setOAuthIsRegister(isRegister: Boolean) {
        oauthIsRegister = isRegister
    }

    private val _oauthResultFlow = kotlinx.coroutines.flow.MutableSharedFlow<Result<UserEntity>>()
    val oauthResultFlow = _oauthResultFlow.asSharedFlow()

    fun handleOAuthAccessToken(accessToken: String) {
        viewModelScope.launch {
            android.util.Log.i("MainViewModel", "Logging in with OAuth Access Token. RegisterOnly=$oauthIsRegister")
            val result = repository.loginWithSupabaseAccessToken(
                accessToken = accessToken,
                isRegisterOnly = oauthIsRegister,
                isLoginOnly = !oauthIsRegister
            )
            if (result.isSuccess) {
                syncUserProfile()
            }
            _oauthResultFlow.emit(result)
        }
    }

    fun loginWithSupabaseAccessToken(
        accessToken: String,
        isRegisterOnly: Boolean,
        isLoginOnly: Boolean,
        onResult: (Result<UserEntity>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.loginWithSupabaseAccessToken(accessToken, isRegisterOnly, isLoginOnly)
            if (result.isSuccess) {
                syncUserProfile()
            }
            onResult(result)
        }
    }

    fun resetPassword(
        email: String,
        otpCode: String,
        newPassword: String,
        onResult: (Result<Boolean>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.resetPassword(email, otpCode, newPassword)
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

    fun saveSupabaseConfig(url: String, key: String, enabled: Boolean, googleClientId: String = "") {
        viewModelScope.launch {
            _isRefreshing.value = true
            repository.saveSupabaseConfig(url, key, enabled, googleClientId)
            _supabaseConfig.value = repository.getSupabaseConfig()
            _isRefreshing.value = false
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

    private fun startBackgroundPollingLoop() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            var counter = 0
            while (true) {
                delay(8000L)
                val active = _activeInbox.value
                if (active != null && _isOnline.value) {
                    repository.fetchMessagesForInbox(active.id)
                }
                counter++
                if (counter % 2 == 0) {
                    syncUserProfile()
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

    // --- Support Messages Operations ---

    fun refreshSupportMessages() {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            if (_isOnline.value) {
                repository.fetchSupportMessages(user.id)
            }
        }
    }

    fun refreshAllSupportMessagesForAdmin() {
        val user = activeUser.value
        if (user == null || !user.isAdmin) return
        viewModelScope.launch {
            if (_isOnline.value) {
                repository.fetchAllSupportMessages()
            }
        }
    }

    fun sendSupportMessage(messageText: String, onComplete: (Boolean) -> Unit) {
        val user = activeUser.value ?: return
        viewModelScope.launch {
            val success = repository.sendSupportMessage(user.id, user.username, messageText)
            onComplete(success)
        }
    }

    fun replySupportMessage(messageId: String, replyText: String, onComplete: (Boolean) -> Unit) {
        val user = activeUser.value
        if (user == null || !user.isAdmin) return
        viewModelScope.launch {
            val success = repository.replySupportMessage(messageId, replyText)
            onComplete(success)
        }
    }

    override fun onCleared() {
        super.onCleared()
        pollingJob?.cancel()
    }
}
