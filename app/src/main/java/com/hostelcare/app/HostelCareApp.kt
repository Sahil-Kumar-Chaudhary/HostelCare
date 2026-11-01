package com.hostelcare.app

import android.app.Application
import com.hostelcare.app.ai.AiComplaintAnalyzer
import com.hostelcare.app.ai.MockAiComplaintAnalyzer
import com.hostelcare.app.data.local.HostelCareDatabase
import com.hostelcare.app.data.local.LocalPhotoStorage
import com.hostelcare.app.data.remote.RetrofitClient
import com.hostelcare.app.data.remote.TokenManager
import com.hostelcare.app.data.repository.HostelRepository
import com.hostelcare.app.data.repository.OfflineFirstHostelRepository
import com.hostelcare.app.ui.theme.ThemeManager

class HostelCareApp : Application() {
    lateinit var database: HostelCareDatabase
    lateinit var repository: HostelRepository
    lateinit var aiAnalyzer: AiComplaintAnalyzer
    lateinit var tokenManager: TokenManager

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
            photoStorage = photoStorage
        )
        aiAnalyzer = MockAiComplaintAnalyzer()
    }
}
