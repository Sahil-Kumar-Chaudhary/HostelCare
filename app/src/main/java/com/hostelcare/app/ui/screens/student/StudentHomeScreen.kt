package com.hostelcare.app.ui.screens.student

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.CircularProgressIndicator
import kotlinx.coroutines.launch
import com.hostelcare.app.utils.NetworkUtils
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.hostelcare.app.AppViewModelFactory
import com.hostelcare.app.HostelCareApp
import com.hostelcare.app.data.model.ComplaintCategory
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.ui.components.StudentBottomNavigation
import com.hostelcare.app.ui.components.HostelCareLogo
import com.hostelcare.app.ui.navigation.Routes
import com.hostelcare.app.ui.screens.auth.CustomTextField
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import com.hostelcare.app.R
import com.hostelcare.app.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudentHomeScreen(navController: NavController, app: HostelCareApp) {
    val factory = AppViewModelFactory(app.repository, app.aiAnalyzer)
    val viewModel: StudentViewModel = viewModel(factory = factory)
    val user by viewModel.currentUser.collectAsStateWithLifecycle(null)
    val complaints by viewModel.complaints.collectAsStateWithLifecycle()
    val unreadCount by viewModel.unreadCount.collectAsStateWithLifecycle()
    val isOfflineMode by viewModel.isOfflineMode.collectAsStateWithLifecycle()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val isSyncingPending by viewModel.isSyncingPending.collectAsStateWithLifecycle()

    var showGuidelinesDialog by remember { mutableStateOf(false) }

    LaunchedEffect(user?.id) {
        if (user != null) {
            viewModel.refreshComplaints()
        }
        viewModel.loadNotifications()
    }
    
    val activeCount = complaints.count { 
        it.status == ComplaintStatus.IN_PROGRESS || it.status == ComplaintStatus.ASSIGNED || it.status == ComplaintStatus.UNDER_REVIEW 
    }
    val pendingCount = complaints.count { it.status == ComplaintStatus.SUBMITTED }
    val resolvedCount = complaints.count { it.status == ComplaintStatus.RESOLVED }

    val greeting = remember {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        when (hour) {
            in 0..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
    }

    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val accentBlue = if (isDark) Color(0xFF60A5FA) else StudentPrimaryBlue
    val mutedText = if (isDark) TextMutedDark else StudentSecondaryText
    val context = LocalContext.current
    val firstName = user?.name?.trim()?.split(" ")?.firstOrNull()?.takeIf { it.isNotBlank() }
    val greetingText = if (firstName != null) "$greeting, $firstName" else greeting

    if (showGuidelinesDialog) {
        AlertDialog(
            onDismissRequest = { showGuidelinesDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                if (isDark) Color(0xFF271A42) else Color(0xFFF5F3FF),
                                RoundedCornerShape(8.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            tint = if (isDark) Color(0xFFA78BFA) else Color(0xFF7C3AED),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        "Hostel Guidelines",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Essential rules for living in HostelCare residences:",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "• Quiet hours are enforced between 10:00 PM and 6:00 AM daily.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "• Maintenance requests must be submitted through this app with room details.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "• For electrical or plumbing emergencies, notify the warden immediately.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        "• Keep common areas, corridors, and washroom facilities clean.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showGuidelinesDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = StudentPrimaryBlue),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Got it")
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(16.dp)
        )
    }

    Scaffold(
        bottomBar = { 
            StudentBottomNavigation(
                navController = navController, 
                currentRoute = Routes.STUDENT_HOME, 
                unreadNotificationCount = unreadCount
            ) 
        },
        containerColor = if (isDark) MaterialTheme.colorScheme.background else StudentLightBg
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(if (isDark) MaterialTheme.colorScheme.background else StudentLightBg)
        ) {
            // Background wave accent at top
            StudentTopWaveAccent(modifier = Modifier.align(Alignment.TopCenter))

            Column(modifier = Modifier.fillMaxSize()) {
                // Header: Logo + Title + Notification bell
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HostelCareLogo(
                        size = 38.dp,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Hostel",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color.White else StudentDarkNavy
                            )
                            Text(
                                text = "Care",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentBlue
                            )
                        }
                        Text(
                            text = "Student Portal",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = mutedText
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = { 
                            navController.navigate(Routes.NOTIFICATIONS) { launchSingleTop = true } 
                        }
                    ) {
                        BadgedBox(
                            badge = {
                                if (unreadCount > 0) {
                                    Badge(
                                        containerColor = Color(0xFFEF4444),
                                        contentColor = Color.White
                                    ) {
                                        Text(
                                            text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsNone,
                                contentDescription = "Notifications",
                                tint = if (isDark) Color.White else StudentDarkNavy,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Greeting Section
                    item {
                        Column {
                            Text(
                                text = "$greetingText \uD83D\uDC4B",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color.White else StudentDarkNavy
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Need something fixed in your room?",
                                fontSize = 13.sp,
                                color = mutedText
                            )
                        }
                    }

                    if (isOfflineMode) {
                        item {
                            OfflineReadOnlyBanner()
                        }
                    }

                    if (pendingSyncCount > 0) {
                        item {
                            PendingSyncStatusBanner(
                                pendingCount = pendingSyncCount,
                                isOfflineMode = isOfflineMode,
                                isSyncing = isSyncingPending,
                                onSyncNow = {
                                    viewModel.syncPendingComplaints { _, msg ->
                                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }

                    // Report Hostel Issue Banner
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 156.dp),
                            shape = RoundedCornerShape(18.dp),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(
                                                Color(0xFF1455D9),
                                                Color(0xFF2563EB),
                                                Color(0xFF3B82F6)
                                            ),
                                            start = Offset.Zero,
                                            end = Offset.Infinite
                                        )
                                    )
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Left Column: Text & Pill Button
                                    Column(
                                        modifier = Modifier.weight(1.2f),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = "Report\nHostel Issue",
                                            fontSize = 19.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            lineHeight = 23.sp
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = "Raise a complaint and\ntrack it easily.",
                                            fontSize = 12.sp,
                                            color = Color.White.copy(alpha = 0.88f),
                                            lineHeight = 16.sp
                                        )
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = Color.White,
                                            shadowElevation = 2.dp,
                                            modifier = Modifier.clickable {
                                                navController.navigate(Routes.NEW_COMPLAINT)
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Add,
                                                    contentDescription = null,
                                                    tint = StudentPrimaryBlue,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Report a Problem",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = StudentPrimaryBlue
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                                    contentDescription = null,
                                                    tint = StudentPrimaryBlue,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Right Column: Building Graphic
                                    Box(
                                        modifier = Modifier.weight(0.9f),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Image(
                                            painter = painterResource(id = R.drawable.hostel_splash_building),
                                            contentDescription = "Hostel Building",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.size(125.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Complaint Statistics (3 Cards: Active, Pending, Resolved)
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StudentStatCard(
                                label = "Active",
                                value = activeCount.toString(),
                                icon = Icons.Default.Description,
                                iconTint = accentBlue,
                                iconBg = if (isDark) Color(0xFF1E3A8A) else Color(0xFFEFF6FF),
                                modifier = Modifier.weight(1f)
                            )
                            StudentStatCard(
                                label = "Pending",
                                value = pendingCount.toString(),
                                icon = Icons.Default.Schedule,
                                iconTint = if (isDark) Color(0xFFFBBF24) else StudentWarningAmber,
                                iconBg = if (isDark) Color(0xFF78350F) else Color(0xFFFFFBEB),
                                modifier = Modifier.weight(1f)
                            )
                            StudentStatCard(
                                label = "Resolved",
                                value = resolvedCount.toString(),
                                icon = Icons.Default.CheckCircle,
                                iconTint = if (isDark) Color(0xFF34D399) else StudentSuccessGreen,
                                iconBg = if (isDark) Color(0xFF064E3B) else Color(0xFFF0FDF4),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // My Complaints Header Row
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "My Complaints",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isDark) Color.White else StudentDarkNavy
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Row(
                                modifier = Modifier.clickable { 
                                    navController.navigate(Routes.MY_COMPLAINTS) {
                                        popUpTo(Routes.STUDENT_HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "View All",
                                    color = accentBlue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = null,
                                    tint = accentBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    // My Complaints Content (Empty State or List)
                    if (complaints.isEmpty()) {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 24.dp, horizontal = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    ComplaintEmptyIllustration(size = 90.dp)
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "No complaints yet",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isDark) Color.White else StudentDarkNavy
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Raise your first complaint to get started.",
                                        fontSize = 12.sp,
                                        color = mutedText,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    } else {
                        items(complaints.take(3), key = { it.id }) { c ->
                            ModernComplaintCard(
                                complaint = c,
                                onClick = { navController.navigate(Routes.complaintDetails(c.id)) }
                            )
                        }
                    }

                    // Quick Actions Header Row
                    item {
                        Text(
                            text = "Quick Actions",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDark) Color.White else StudentDarkNavy
                        )
                    }

                    // Quick Actions Row (3 Cards: Report Problem, Hostel Guidelines, Contact Warden)
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            StudentQuickActionCard(
                                title = "Report\nProblem",
                                icon = Icons.Default.Build,
                                cardBg = if (isDark) Color(0xFF162544) else Color(0xFFEFF6FF),
                                tintColor = accentBlue,
                                modifier = Modifier.weight(1f),
                                onClick = { navController.navigate(Routes.NEW_COMPLAINT) }
                            )
                            StudentQuickActionCard(
                                title = "Hostel\nGuidelines",
                                icon = Icons.AutoMirrored.Filled.MenuBook,
                                cardBg = if (isDark) Color(0xFF271A42) else Color(0xFFF5F3FF),
                                tintColor = if (isDark) Color(0xFFA78BFA) else Color(0xFF7C3AED),
                                modifier = Modifier.weight(1f),
                                onClick = { showGuidelinesDialog = true }
                            )
                            StudentQuickActionCard(
                                title = "Contact\nWarden",
                                icon = Icons.Default.Phone,
                                cardBg = if (isDark) Color(0xFF133622) else Color(0xFFF0FDF4),
                                tintColor = if (isDark) Color(0xFF34D399) else StudentSuccessGreen,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    val intent = android.content.Intent(android.content.Intent.ACTION_DIAL).apply {
                                        data = android.net.Uri.parse("tel:+1234567890")
                                    }
                                    try {
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        android.widget.Toast.makeText(context, "Cannot open dialer", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StudentStatCard(
    label: String,
    value: String,
    icon: ImageVector,
    iconTint: Color,
    iconBg: Color,
    modifier: Modifier = Modifier
) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val labelColor = if (isDark) TextMutedDark else StudentSecondaryText

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 12.dp)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .background(iconBg, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = value,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = labelColor,
                maxLines = 1
            )
        }
    }
}

@Composable
fun StudentQuickActionCard(
    title: String,
    icon: ImageVector,
    cardBg: Color,
    tintColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, tintColor.copy(alpha = 0.2f)),
        shadowElevation = 0.5.dp
    ) {
        Column(
            modifier = Modifier.padding(vertical = 16.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tintColor,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = tintColor,
                textAlign = TextAlign.Center,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
fun StatCard(label: String, value: String, icon: ImageVector, bg: Color, iconColor: Color, modifier: Modifier = Modifier) {
    StudentStatCard(label, value, icon, iconColor, bg, modifier)
}

@Composable
fun QuickActionCard(label: String, icon: ImageVector, bg: Color, fg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    StudentQuickActionCard(label, icon, bg, fg, modifier, onClick)
}

@Composable
fun FormField(label: String, required: Boolean = false, content: @Composable () -> Unit) {
    Column {
        Row {
            Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.Medium)
            if (required) {
                Text(" *", fontSize = 13.sp, color = DangerRed)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewComplaintScreen(navController: NavController, app: HostelCareApp) {
    val factory = AppViewModelFactory(app.repository, app.aiAnalyzer)
    val viewModel: StudentViewModel = viewModel(factory = factory)
    val user by viewModel.currentUser.collectAsStateWithLifecycle(null)
    val draft by viewModel.draftComplaint.collectAsStateWithLifecycle()
    val isOfflineMode by viewModel.isOfflineMode.collectAsStateWithLifecycle()
    
    var title by remember(draft) { mutableStateOf(draft?.title ?: "") }
    var category by remember(draft) { mutableStateOf(if (draft?.category == ComplaintCategory.OTHER) "" else draft?.category?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "") }
    var hostelBlock by remember(draft, user) { mutableStateOf(draft?.hostelBlock?.takeIf { it.isNotBlank() } ?: user?.hostelBlock ?: "") }
    var room by remember(draft, user) { mutableStateOf(draft?.roomNumber?.takeIf { it.isNotBlank() } ?: user?.roomNumber ?: "") }
    var desc by remember(draft) { mutableStateOf(draft?.description ?: "") }
    
    var showPhotoSheet by remember { mutableStateOf(false) }
    var selectedImageUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var cameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var imageSizeError by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    
    var categoryExpanded by remember { mutableStateOf(false) }
    var hostelExpanded by remember { mutableStateOf(false) }

    val state = viewModel.newComplaintState.collectAsStateWithLifecycle().value
    val isSubmitting = state is NewComplaintState.Submitting

    LaunchedEffect(state) {
        if (state is NewComplaintState.Error) {
            snackbarHostState.showSnackbar((state as NewComplaintState.Error).message)
            viewModel.clearSubmissionError()
        } else if (state is NewComplaintState.Success) {
            val successState = state as NewComplaintState.Success
            if (successState.isQueuedOffline) {
                android.widget.Toast.makeText(
                    context,
                    "Complaint saved offline. It will sync automatically when connected.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            viewModel.selectedPhotoBytes = null
            viewModel.selectedPhotoMimeType = null
            selectedImageUri = null
            navController.popBackStack()
            navController.navigate(Routes.complaintDetails(successState.complaintId))
            viewModel.resetComplaintState()
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val outStream = java.io.ByteArrayOutputStream()
            var valid = true
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                val bitmap = android.graphics.BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                if (bitmap != null) {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, outStream)
                    val bytes = outStream.toByteArray()
                    if (bytes.size > 5 * 1024 * 1024) {
                        imageSizeError = "Image is too large. Please choose another photo."
                        valid = false
                    } else {
                        imageSizeError = null
                        selectedImageUri = uri
                        viewModel.selectedPhotoBytes = bytes
                        viewModel.selectedPhotoMimeType = "image/jpeg"
                    }
                }
            } catch (e: Exception) {
                valid = false
            }
            if (!valid && imageSizeError == null) {
                imageSizeError = "Unable to process image."
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success && cameraUri != null) {
            val uri = cameraUri!!
            val outStream = java.io.ByteArrayOutputStream()
            var valid = true
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                val bitmap = android.graphics.BitmapFactory.decodeStream(inputStream)
                inputStream?.close()
                if (bitmap != null) {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, outStream)
                    val bytes = outStream.toByteArray()
                    if (bytes.size > 5 * 1024 * 1024) {
                        imageSizeError = "Image is too large. Please choose another photo."
                        valid = false
                    } else {
                        imageSizeError = null
                        selectedImageUri = uri
                        viewModel.selectedPhotoBytes = bytes
                        viewModel.selectedPhotoMimeType = "image/jpeg"
                    }
                }
            } catch (e: Exception) {
                valid = false
            }
            if (!valid && imageSizeError == null) {
                imageSizeError = "Unable to process image."
            }
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (isGranted) {
            try {
                val tempFile = java.io.File.createTempFile("complaint_", ".jpg", context.cacheDir).apply {
                    createNewFile()
                    deleteOnExit()
                }
                val uri = androidx.core.content.FileProvider.getUriForFile(context, "com.hostelcare.app.fileprovider", tempFile)
                cameraUri = uri
                cameraLauncher.launch(uri)
            } catch (e: Exception) {
                imageSizeError = "Unable to launch camera."
            }
        } else {
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Camera permission is required to take a photo.")
            }
        }
    }

    val inputColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surface,
        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
        focusedTextColor = MaterialTheme.colorScheme.onSurface,
        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
        focusedBorderColor = PrimaryBlue,
        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
        focusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unfocusedLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unfocusedTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("New Complaint", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {
            if (isOfflineMode || !NetworkUtils.isNetworkAvailable(context)) {
                item {
                    OfflineReadOnlyBanner(
                        message = "You're offline. Complaints & photos are saved locally and sync automatically once connected."
                    )
                }
            }

            if (user?.hostelName.isNullOrBlank()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Hostel Information Missing",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "Please complete your hostel information in your profile before submitting a complaint.",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = { navController.navigate(Routes.EDIT_PROFILE) },
                                colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Complete Profile")
                            }
                        }
                    }
                }
            }

            item {
                FormField("Problem Title", required = true) {
                    OutlinedTextField(
                        value = title, onValueChange = { title = it },
                        placeholder = { Text("e.g. Water leakage in bathroom", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        leadingIcon = { Icon(Icons.Default.Description, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = inputColors
                    )
                }
            }
            
            item {
                FormField("Category", required = false) {
                    Box {
                        OutlinedTextField(
                            value = category, onValueChange = { },
                            placeholder = { Text("Select category", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            leadingIcon = { Icon(Icons.Default.Build, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            trailingIcon = { Icon(Icons.Default.KeyboardArrowDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            modifier = Modifier.fillMaxWidth(), readOnly = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = inputColors
                        )
                        Box(modifier = Modifier.matchParentSize().clickable { categoryExpanded = true })
                        DropdownMenu(expanded = categoryExpanded, onDismissRequest = { categoryExpanded = false }, modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
                            listOf("Plumbing", "Electrical", "Internet/WiFi", "Cleaning", "Furniture", "Other").forEach { cat ->
                                DropdownMenuItem(text = { Text(cat, color = MaterialTheme.colorScheme.onSurface) }, onClick = { category = cat; categoryExpanded = false })
                            }
                        }
                    }
                }
            }
            
            item {
                FormField("Hostel", required = false) {
                    OutlinedTextField(
                        value = user?.hostelName?.takeIf { it.isNotBlank() } ?: "Not Assigned",
                        onValueChange = { },
                        placeholder = { Text("Hostel name", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        leadingIcon = { Icon(Icons.Default.Home, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier.fillMaxWidth(),
                        readOnly = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = inputColors
                    )
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.weight(1f)) {
                        FormField("Block", required = true) {
                            OutlinedTextField(
                                value = hostelBlock,
                                onValueChange = { hostelBlock = it },
                                placeholder = { Text("e.g. Block B", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                leadingIcon = { Icon(Icons.Default.Domain, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = inputColors
                            )
                        }
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        FormField("Room Number", required = true) {
                            OutlinedTextField(
                                value = room,
                                onValueChange = { room = it },
                                placeholder = { Text("e.g. 101", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                leadingIcon = { Icon(Icons.Default.MeetingRoom, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = inputColors
                            )
                        }
                    }
                }
            }
            
            item {
                FormField("Description", required = true) {
                    OutlinedTextField(
                        value = desc, onValueChange = { desc = it },
                        placeholder = { Text("Provide details about the issue...", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = inputColors
                    )
                }
            }
            
            item {
                FormField("Add Photo (Optional)", required = false) {
                    if (selectedImageUri != null) {
                        Box(modifier = Modifier.fillMaxWidth().height(160.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                            UriImage(selectedImageUri.toString(), modifier = Modifier.fillMaxSize(), shape = RoundedCornerShape(12.dp), fallbackIcon = Icons.Default.HideImage)
                            Row(modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                                IconButton(onClick = { showPhotoSheet = true }, modifier = Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha=0.85f), CircleShape).size(36.dp)) {
                                    Icon(Icons.Default.Edit, "Change photo", tint = PrimaryBlue, modifier = Modifier.size(20.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                                IconButton(onClick = { 
                                    selectedImageUri = null
                                    viewModel.selectedPhotoBytes = null
                                    viewModel.selectedPhotoMimeType = null
                                }, modifier = Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha=0.85f), CircleShape).size(36.dp)) {
                                    Icon(Icons.Default.Close, "Remove photo", tint = DangerRed, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    } else {
                        Column {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(120.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).border(1.dp, PrimaryBlue.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).clickable { showPhotoSheet = true },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.AddPhotoAlternate, null, tint = PrimaryBlue, modifier = Modifier.size(28.dp))
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text("Tap to add photo", color = PrimaryBlue, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("Supports JPG, PNG (Max 5 MB)", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                                }
                            }
                            if (imageSizeError != null) {
                                Text(imageSizeError!!, color = DangerRed, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            }
            
            item {
                Button(
                    onClick = {
                        if (user?.hostelName.isNullOrBlank()) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("Please complete your hostel information in your profile before submitting a complaint.")
                            }
                            return@Button
                        }
                        val catEnum = when (category) {
                            "Plumbing" -> com.hostelcare.app.data.model.ComplaintCategory.PLUMBING
                            "Electrical" -> com.hostelcare.app.data.model.ComplaintCategory.ELECTRICAL
                            "Internet/WiFi" -> com.hostelcare.app.data.model.ComplaintCategory.INTERNET
                            "Cleaning" -> com.hostelcare.app.data.model.ComplaintCategory.CLEANING
                            "Furniture" -> com.hostelcare.app.data.model.ComplaintCategory.FURNITURE
                            else -> com.hostelcare.app.data.model.ComplaintCategory.OTHER
                        }
                        val complaint = com.hostelcare.app.data.model.Complaint(
                            title = title,
                            description = desc,
                            category = catEnum,
                            hostelBlock = hostelBlock,
                            roomNumber = room,
                            hostelName = user?.hostelName ?: "",
                            studentId = user?.id ?: user?.studentId ?: "UNKNOWN"
                        )
                        viewModel.startNewComplaint(complaint)
                        viewModel.submitComplaint()
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    enabled = !isSubmitting && !user?.hostelName.isNullOrBlank() && title.isNotBlank() && desc.isNotBlank() && hostelBlock.isNotBlank() && room.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = PrimaryBlue)
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Color.White)
                    } else {
                        Text("Submit Complaint", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null)
                    }
                }
            }
        }
    }
    
    if (showPhotoSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPhotoSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Add Photo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = PrimaryBlue)
                Spacer(Modifier.height(16.dp))
                ListItem(
                    headlineContent = { Text("Choose from Gallery", color = MaterialTheme.colorScheme.onSurface) },
                    leadingContent = { Icon(Icons.Default.PhotoLibrary, null, tint = PrimaryBlue) },
                    modifier = Modifier.clickable {
                        showPhotoSheet = false
                        photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
                ListItem(
                    headlineContent = { Text("Take Photo", color = MaterialTheme.colorScheme.onSurface) },
                    leadingContent = { Icon(Icons.Default.CameraAlt, null, tint = PrimaryBlue) },
                    modifier = Modifier.clickable {
                        showPhotoSheet = false
                        cameraPermissionLauncher.launch(android.Manifest.permission.CAMERA)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                )
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}