package com.hostelcare.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import com.hostelcare.app.ai.AiComplaintAnalyzer
import com.hostelcare.app.ai.MockAiComplaintAnalyzer
import com.hostelcare.app.data.local.HostelCareDatabase
import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.data.remote.RetrofitClient
import com.hostelcare.app.data.remote.TokenManager
import com.hostelcare.app.data.repository.HostelRepository
import com.hostelcare.app.data.repository.OfflineFirstHostelRepository
import com.hostelcare.app.data.sync.ComplaintSyncScheduler
import com.hostelcare.app.ui.theme.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HostelCareApp : Application() {
    lateinit var database: HostelCareDatabase
    lateinit var repository: HostelRepository
    lateinit var aiAnalyzer: AiComplaintAnalyzer
    lateinit var tokenManager: TokenManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ThemeManager.init(this)
        database = HostelCareDatabase.getInstance(this)
        tokenManager = TokenManager(this)
        val apiService = RetrofitClient.create(tokenManager)
        val photoStorage = LocalPhotoStorage(this)

        repository = OfflineFirstHostelRepository(
            context = this,
            apiService = apiService,
            tokenManager = tokenManager,
            database = database,
            photoStorage = photoStorage,
            syncTrigger = ComplaintSyncScheduler.createTrigger(this)
        )
        aiAnalyzer = MockAiComplaintAnalyzer()

        appScope.launch {
            ComplaintSyncScheduler.scheduleSyncIfPending(this@HostelCareApp, database)
        }
        registerConnectivitySyncCallback()
    }

    private fun registerConnectivitySyncCallback() {
        runCatching {
            val connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    appScope.launch {
                        ComplaintSyncScheduler.scheduleSyncIfPending(this@HostelCareApp, database)
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                connectivityManager.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                connectivityManager.registerNetworkCallback(request, callback)
            }
        }
    }
}
