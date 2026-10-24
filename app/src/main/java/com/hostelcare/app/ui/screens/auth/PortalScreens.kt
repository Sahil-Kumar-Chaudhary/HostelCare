package com.hostelcare.app.ui.screens.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.hostelcare.app.R
import com.hostelcare.app.AppViewModelFactory
import com.hostelcare.app.HostelCareApp
import com.hostelcare.app.data.model.Role
import com.hostelcare.app.ui.navigation.Routes
import com.hostelcare.app.ui.theme.*

/**
 * Portal Selection Screen
 * Serves as the initial entry point when no authenticated session is active.
 * Presents clear pathways to Student, Warden, and Maintenance Staff portals.
 */
@Composable
fun PortalSelectionScreen(navController: NavController, app: HostelCareApp) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    var showAboutDialog by remember { mutableStateOf(false) }

    if (showAboutDialog) {
        AboutAppDialog(onDismiss = { showAboutDialog = false })
    }

    AuthScreenScaffold(isDark = isDark) {
        val totalWidth = maxWidth
        val totalHeight = maxHeight
        val isNarrow = totalWidth < 360.dp
        val isShort = totalHeight < 700.dp

        val buildingWidth = if (isNarrow) 140.dp else if (isShort) 150.dp else 170.dp
        val cardSpacing = if (isShort) 8.dp else 10.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isNarrow) 16.dp else 22.dp)
                .padding(top = if (isShort) 8.dp else 14.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 480.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top-right action: "? About App"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AuthTopBarPillButton(
                        text = "About App",
                        icon = Icons.Default.Help,
                        onClick = { showAboutDialog = true },
                        isDark = isDark
                    )
                }

                Spacer(modifier = Modifier.height(if (isShort) 6.dp else 10.dp))

                // Modern hostel building illustration
                Box(contentAlignment = Alignment.Center) {
                    if (isDark) {
                        Box(
                            modifier = Modifier
                                .size(buildingWidth * 0.85f)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(
                                            Color(0xFF38BDF8).copy(alpha = 0.20f),
                                            Color(0xFF1E3A8A).copy(alpha = 0.08f),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                    }

                    Image(
                        painter = painterResource(id = R.drawable.hostel_splash_building),
                        contentDescription = "HostelCare Campus Building",
                        modifier = Modifier
                            .width(buildingWidth)
                            .aspectRatio(336f / 260f),
                        contentScale = ContentScale.Fit
                    )
                }

                Spacer(modifier = Modifier.height(if (isShort) 6.dp else 8.dp))

                // Branding Title: "HostelCare"
                Text(
                    text = buildAnnotatedString {
                        withStyle(
                            SpanStyle(
                                color = if (isDark) Color(0xFFF8FAFC) else Color(0xFF101828),
                                fontWeight = FontWeight.Bold,
                                fontSize = if (isNarrow) 26.sp else 30.sp,
                                letterSpacing = (-0.5).sp
                            )
                        ) {
                            append("Hostel")
                        }
                        withStyle(
                            SpanStyle(
                                color = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF),
                                fontWeight = FontWeight.Bold,
                                fontSize = if (isNarrow) 26.sp else 30.sp,
                                letterSpacing = (-0.5).sp
                            )
                        ) {
                            append("Care")
                        }
                    },
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(3.dp))

                // Tagline
                Text(
                    text = "Safe Hostel. Happy Students.",
                    fontSize = if (isNarrow) 13.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085)
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Subtle horizontal accent pill
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(2.5.dp)
                        .clip(CircleShape)
                        .background(if (isDark) Color(0xFF334155) else Color(0xFFCBD5E1))
                )

                Spacer(modifier = Modifier.height(if (isShort) 10.dp else 14.dp))

                // Welcome Section
                Text(
                    text = "Welcome to HostelCare",
                    fontSize = if (isNarrow) 19.sp else 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isDark) Color(0xFFF8FAFC) else Color(0xFF101828)
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "Choose your portal to continue",
                    fontSize = if (isNarrow) 13.sp else 14.sp,
                    color = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085)
                )

                Spacer(modifier = Modifier.height(if (isShort) 12.dp else 16.dp))

                // Card 1: Student Portal
                PortalSelectionOptionCard(
                    title = "Student Portal",
                    description = "Submit complaints and track progress",
                    icon = Icons.Default.School,
                    accentColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF),
                    iconContainerColor = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.4f) else Color(0xFFEFF4FF),
                    onClick = {
                        navController.navigate(Routes.LOGIN) { launchSingleTop = true }
                    },
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(cardSpacing))

                // Card 2: Warden Portal
                PortalSelectionOptionCard(
                    title = "Warden Portal",
                    description = "Manage complaints, assign staff and monitor work",
                    icon = Icons.Default.Security,
                    accentColor = if (isDark) Color(0xFFFB923C) else Color(0xFFEA580C),
                    iconContainerColor = if (isDark) Color(0xFF7C2D12).copy(alpha = 0.4f) else Color(0xFFFFF7ED),
                    onClick = {
                        navController.navigate(Routes.WARDEN_LOGIN) { launchSingleTop = true }
                    },
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(cardSpacing))

                // Card 3: Maintenance Staff Portal
                PortalSelectionOptionCard(
                    title = "Maintenance Staff Portal",
                    description = "View assigned tasks and update repair progress",
                    icon = Icons.Default.Build,
                    accentColor = if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A),
                    iconContainerColor = if (isDark) Color(0xFF064E3B).copy(alpha = 0.4f) else Color(0xFFF0FDF4),
                    onClick = {
                        navController.navigate(Routes.STAFF_LOGIN) { launchSingleTop = true }
                    },
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(if (isShort) 16.dp else 22.dp))

                // Footer Section
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Groups,
                            contentDescription = null,
                            tint = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085),
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = "One app for a better hostel experience",
                            fontSize = 12.sp,
                            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085)
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Small blue dash accent underneath
                    Box(
                        modifier = Modifier
                            .width(32.dp)
                            .height(2.5.dp)
                            .clip(CircleShape)
                            .background(if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF))
                    )
                }
            }
        }
    }
}

/**
 * Adaptive layout helper that positions the footer at the bottom of the safe screen area
 * when vertical space is sufficient, while allowing smooth natural scrolling with minimum
 * spacing when vertical space is constrained.
 */
@Composable
private fun AdaptivePortalLayout(
    minViewportHeight: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    minSpacingBetween: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable () -> Unit,
    footer: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val minViewportHeightPx = with(density) { minViewportHeight.roundToPx() }
    val minSpacingPx = with(density) { minSpacingBetween.roundToPx() }

    Layout(
        content = {
            Box(modifier = Modifier.fillMaxWidth()) { content() }
            Box(modifier = Modifier.fillMaxWidth()) { footer() }
        },
        modifier = modifier
    ) { measurables, constraints ->
        val looseConstraints = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val contentPlaceable = measurables[0].measure(looseConstraints)
        val footerPlaceable = measurables[1].measure(looseConstraints)

        val totalContentHeight = contentPlaceable.height + minSpacingPx + footerPlaceable.height
        val layoutHeight = maxOf(totalContentHeight, minViewportHeightPx)
        val layoutWidth = maxOf(constraints.minWidth, maxOf(contentPlaceable.width, footerPlaceable.width))

        layout(layoutWidth, layoutHeight) {
            contentPlaceable.placeRelative(0, 0)
            val footerY = layoutHeight - footerPlaceable.height
            footerPlaceable.placeRelative(0, footerY)
        }
    }
}

/**
 * Reusable clickable Portal selection card
 */
@Composable
fun PortalCard(
    title: String,
    description: String,
    icon: ImageVector,
    iconTint: Color,
    iconContainerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isNarrow: Boolean = false,
    cardMinHeight: androidx.compose.ui.unit.Dp = 74.dp
) {
    val isCompact = cardMinHeight <= 72.dp
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)),
        shadowElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = cardMinHeight)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isNarrow) 12.dp else 16.dp,
                    vertical = if (isCompact) 10.dp else 13.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(if (isCompact || isNarrow) 44.dp else 50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconContainerColor),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(if (isCompact || isNarrow) 22.dp else 26.dp)
                )
            }
            Spacer(modifier = Modifier.width(if (isNarrow) 10.dp else 14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = title,
                    fontSize = if (isNarrow) 15.sp else 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    fontSize = if (isNarrow) 12.sp else 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = if (isNarrow) 15.5.sp else 17.5.sp
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Campus illustration banner mimicking the hostel building with soft accents
 */
@Composable
private fun CampusIllustrationBanner(
    bannerHeight: androidx.compose.ui.unit.Dp = 88.dp,
    bannerWidth: androidx.compose.ui.unit.Dp = 226.dp
) {
    val treeSize = if (bannerHeight < 80.dp) 18.dp else if (bannerHeight < 95.dp) 22.dp else 26.dp
    val buildingSize = if (bannerHeight < 80.dp) 38.dp else if (bannerHeight < 95.dp) 46.dp else 56.dp
    val cloudSize = if (bannerHeight < 80.dp) 12.dp else 14.dp
    val cornerRadius = if (bannerHeight < 80.dp) 18.dp else 22.dp

    Box(
        modifier = Modifier
            .size(width = bannerWidth, height = bannerHeight)
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                if (MaterialTheme.colorScheme.surface == Color.White) Color(0xFFF0F6FE)
                else MaterialTheme.colorScheme.surface
            )
            .border(
                1.dp,
                MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                RoundedCornerShape(cornerRadius)
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.Center
            ) {
                // Left tree accent
                Icon(
                    imageVector = Icons.Default.Park,
                    contentDescription = null,
                    tint = Color(0xFF4ADE80),
                    modifier = Modifier.size(treeSize)
                )
                Spacer(modifier = Modifier.width(6.dp))
                // Central Campus Building
                Icon(
                    imageVector = Icons.Default.Apartment,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(buildingSize)
                )
                Spacer(modifier = Modifier.width(6.dp))
                // Right tree accent
                Icon(
                    imageVector = Icons.Default.Park,
                    contentDescription = null,
                    tint = Color(0xFF22C55E),
                    modifier = Modifier.size(treeSize)
                )
            }
            if (bannerHeight >= 76.dp) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Cloud,
                        contentDescription = null,
                        tint = Color(0xFF93C5FD).copy(alpha = 0.6f),
                        modifier = Modifier.size(cloudSize)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Icon(
                        imageVector = Icons.Default.Cloud,
                        contentDescription = null,
                        tint = Color(0xFF93C5FD).copy(alpha = 0.6f),
                        modifier = Modifier.size(cloudSize - 2.dp)
                    )
                }
            }
        }
    }
}

/**
 * Shared top navigation bar with Switch Portal action button aligned to the top-right
 */
@Composable
fun AuthTopBar(
    onSwitchPortal: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = onSwitchPortal,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = Icons.Default.GridView,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Switch Portal",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Hero avatar badge for login screens
 */
@Composable
fun RoleHeroBadge(
    icon: ImageVector,
    iconTint: Color,
    containerColor: Color,
    badgeIcon: ImageVector? = null,
    badgeTint: Color? = null,
    modifier: Modifier = Modifier,
    badgeSize: androidx.compose.ui.unit.Dp = 104.dp
) {
    Box(
        modifier = modifier
            .size(badgeSize)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size((badgeSize.value * 0.56f).dp)
        )
        if (badgeIcon != null && badgeTint != null) {
            val subBadgeSize = (badgeSize.value * 0.28f).dp
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = (-2).dp, y = (-2).dp)
                    .size(subBadgeSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = badgeIcon,
                    contentDescription = null,
                    tint = badgeTint,
                    modifier = Modifier.size((subBadgeSize.value * 0.60f).dp)
                )
            }
        }
    }
}

/**
 * Access Notice Card for administrative and staff login screens
 */
@Composable
fun AccessNoticeCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = message,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

/**
 * Dialog explaining about the application
 */
@Composable
fun AboutAppDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "About HostelCare",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "HostelCare is a comprehensive digital living platform designed to modernize hostel maintenance and community living.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "• Student Portal: Lodge room issues, attach photo evidence, track live status, and get Gemini AI repair insights.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "• Warden Portal: Monitor complaints, triage urgency, and coordinate facility operations.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "• Maintenance Staff: Manage work orders, update repair progress, and record resolutions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "HostelCare v1.0 • Safe Hostel. Happy Students.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", fontWeight = FontWeight.Bold)
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp)
    )
}

/**
 * Dialog for Forgot Password
 */
@Composable
fun ForgotPasswordDialog(portalTitle: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Reset Password", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        },
        text = {
            Text(
                text = "Password reset for $portalTitle accounts is managed by the campus hostel administration. Please contact your hostel warden or administrator with your registered credentials to reset your password.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Understood", fontWeight = FontWeight.Bold)
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp)
    )
}

/**
 * Warden Login Screen
 */
@Composable
fun WardenLoginScreen(navController: NavController, app: HostelCareApp) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val factory = AppViewModelFactory(app.repository, app.aiAnalyzer)
    val viewModel: AuthViewModel = viewModel(factory = factory)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rememberMe by remember { mutableStateOf(true) }
    var showForgotDialog by remember { mutableStateOf(false) }
    var customErrorMessage by remember { mutableStateOf<String?>(null) }

    // Intercept system back to return to Portal Selection
    BackHandler {
        viewModel.resetState()
        navController.navigate(Routes.PORTAL_SELECTION) {
            popUpTo(Routes.PORTAL_SELECTION) { inclusive = true }
        }
    }

    if (showForgotDialog) {
        ForgotPasswordDialog(portalTitle = "Chief Warden", onDismiss = { showForgotDialog = false })
    }

    // Role-aware security validation
    LaunchedEffect(uiState) {
        if (uiState is AuthState.Success) {
            val user = app.repository.getCurrentUser()
            if (user != null && user.role == Role.WARDEN) {
                viewModel.resetState()
                navController.navigate(Routes.WARDEN_HOME) {
                    popUpTo(Routes.PORTAL_SELECTION) { inclusive = true }
                }
            } else {
                viewModel.resetState()
                app.repository.logout()
                customErrorMessage = "This account is not a warden account. Please use the appropriate portal."
            }
        }
    }

    AuthScreenScaffold(isDark = isDark) {
        val totalWidth = maxWidth
        val isNarrow = totalWidth < 360.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isNarrow) 16.dp else 24.dp)
                .padding(top = 12.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top Action: "⊞ Switch Portal"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AuthTopBarPillButton(
                        text = "Switch Portal",
                        icon = Icons.Default.GridView,
                        onClick = {
                            viewModel.resetState()
                            navController.navigate(Routes.PORTAL_SELECTION) {
                                popUpTo(Routes.PORTAL_SELECTION) { inclusive = true }
                            }
                        },
                        isDark = isDark
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Hero: Chief Warden
                AuthRoleHeroHeader(
                    prefixTitle = "Chief Warden",
                    accentTitle = "Login",
                    subtitle = "Manage hostel complaints, assign staff and monitor work across the campus",
                    heroIcon = Icons.Default.Security,
                    heroIconTint = if (isDark) Color(0xFFFB923C) else Color(0xFFEA580C),
                    heroContainerColor = if (isDark) Color(0xFF7C2D12).copy(alpha = 0.4f) else Color(0xFFFFF7ED),
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Email field
                AuthInputField(
                    value = email,
                    onValueChange = {
                        email = it
                        customErrorMessage = null
                    },
                    placeholder = "Email",
                    leadingIcon = Icons.Default.MailOutline,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Password field
                AuthInputField(
                    value = password,
                    onValueChange = {
                        password = it
                        customErrorMessage = null
                    },
                    placeholder = "Password",
                    leadingIcon = Icons.Default.Lock,
                    isPassword = true,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Remember me & Forgot Password Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { rememberMe = !rememberMe }
                    ) {
                        Checkbox(
                            checked = rememberMe,
                            onCheckedChange = { rememberMe = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF)
                            )
                        )
                        Text(
                            text = "Remember me",
                            fontSize = 13.sp,
                            color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF344054)
                        )
                    }

                    Text(
                        text = "Forgot Password?",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF),
                        modifier = Modifier.clickable { showForgotDialog = true }
                    )
                }

                if (customErrorMessage != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DangerRed.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = customErrorMessage!!,
                            color = DangerRed,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(12.dp),
                            lineHeight = 18.sp
                        )
                    }
                } else if (uiState is AuthState.Error) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DangerRed.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = (uiState as AuthState.Error).message,
                            color = DangerRed,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(12.dp),
                            lineHeight = 18.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Log In Button
                AuthPrimaryButton(
                    text = "Log In",
                    onClick = {
                        if (email.isBlank() || password.isBlank()) {
                            customErrorMessage = "Please enter your email and password"
                            return@AuthPrimaryButton
                        }
                        customErrorMessage = null
                        viewModel.login(email.trim(), password, portal = "warden")
                    },
                    isLoading = uiState is AuthState.Loading,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Information Notice Card
                AuthNoticeCard(
                    title = "Warden account is provided by the administration.",
                    message = "If you don't have an account, please contact the hostel administration.",
                    isDark = isDark
                )
            }
        }
    }
}

/**
 * Maintenance Staff Login Screen
 */
@Composable
fun StaffLoginScreen(navController: NavController, app: HostelCareApp) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val factory = AppViewModelFactory(app.repository, app.aiAnalyzer)
    val viewModel: AuthViewModel = viewModel(factory = factory)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rememberMe by remember { mutableStateOf(true) }
    var showForgotDialog by remember { mutableStateOf(false) }
    var customErrorMessage by remember { mutableStateOf<String?>(null) }

    // Intercept system back to return to Portal Selection
    BackHandler {
        viewModel.resetState()
        navController.navigate(Routes.PORTAL_SELECTION) {
            popUpTo(Routes.PORTAL_SELECTION) { inclusive = true }
        }
    }

    if (showForgotDialog) {
        ForgotPasswordDialog(portalTitle = "Maintenance Staff", onDismiss = { showForgotDialog = false })
    }

    // Role-aware security validation
    LaunchedEffect(uiState) {
        if (uiState is AuthState.Success) {
            val user = app.repository.getCurrentUser()
            if (user != null && user.role == Role.STAFF) {
                viewModel.resetState()
                navController.navigate(Routes.STAFF_HOME) {
                    popUpTo(Routes.PORTAL_SELECTION) { inclusive = true }
                }
            } else {
                // Mismatched role: a student or warden account was entered
                viewModel.resetState()
                app.repository.logout()
                customErrorMessage = "This account is not a maintenance staff account. Please use the appropriate portal."
            }
        }
    }

    AuthScreenScaffold(isDark = isDark) {
        val totalWidth = maxWidth
        val isNarrow = totalWidth < 360.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isNarrow) 16.dp else 24.dp)
                .padding(top = 12.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 460.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top Action: "⊞ Switch Portal"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AuthTopBarPillButton(
                        text = "Switch Portal",
                        icon = Icons.Default.GridView,
                        onClick = {
                            viewModel.resetState()
                            navController.navigate(Routes.PORTAL_SELECTION) {
                                popUpTo(Routes.PORTAL_SELECTION) { inclusive = true }
                            }
                        },
                        isDark = isDark
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Hero: Maintenance Staff
                AuthRoleHeroHeader(
                    prefixTitle = "Maintenance Staff",
                    accentTitle = "Login",
                    subtitle = "Access your account to view assigned tasks and update repair progress",
                    heroIcon = Icons.Default.Build,
                    heroIconTint = if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A),
                    heroContainerColor = if (isDark) Color(0xFF064E3B).copy(alpha = 0.4f) else Color(0xFFF0FDF4),
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Email field
                AuthInputField(
                    value = email,
                    onValueChange = {
                        email = it
                        customErrorMessage = null
                    },
                    placeholder = "Email",
                    leadingIcon = Icons.Default.MailOutline,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Password field
                AuthInputField(
                    value = password,
                    onValueChange = {
                        password = it
                        customErrorMessage = null
                    },
                    placeholder = "Password",
                    leadingIcon = Icons.Default.Lock,
                    isPassword = true,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Remember me & Forgot Password Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { rememberMe = !rememberMe }
                    ) {
                        Checkbox(
                            checked = rememberMe,
                            onCheckedChange = { rememberMe = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF)
                            )
                        )
                        Text(
                            text = "Remember me",
                            fontSize = 13.sp,
                            color = if (isDark) Color(0xFFCBD5E1) else Color(0xFF344054)
                        )
                    }

                    Text(
                        text = "Forgot Password?",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF),
                        modifier = Modifier.clickable { showForgotDialog = true }
                    )
                }

                if (customErrorMessage != null) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DangerRed.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = customErrorMessage!!,
                            color = DangerRed,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(12.dp),
                            lineHeight = 18.sp
                        )
                    }
                } else if (uiState is AuthState.Error) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DangerRed.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = (uiState as AuthState.Error).message,
                            color = DangerRed,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(12.dp),
                            lineHeight = 18.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Log In Button
                AuthPrimaryButton(
                    text = "Log In",
                    onClick = {
                        if (email.isBlank() || password.isBlank()) {
                            customErrorMessage = "Please enter your email and password"
                            return@AuthPrimaryButton
                        }
                        customErrorMessage = null
                        viewModel.login(email.trim(), password, portal = "staff")
                    },
                    isLoading = uiState is AuthState.Loading,
                    isDark = isDark
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Information Notice Card
                AuthNoticeCard(
                    title = "Staff account is provided by the administration.",
                    message = "If you don't have an account, please contact the hostel administration.",
                    isDark = isDark
                )
            }
        }
    }
}

/**
 * Warden Placeholder Screen
 * Safe destination for authenticated Warden sessions prior to full Warden Dashboard rollout in Step 3.
 * Preserves authorization, prevents incorrect dashboard routing, and supports verified logout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WardenPlaceholderScreen(navController: NavController, app: HostelCareApp) {
    val factory = AppViewModelFactory(app.repository, app.aiAnalyzer)
    val authViewModel: AuthViewModel = viewModel(factory = factory)
    val currentUser by authViewModel.currentUser.collectAsStateWithLifecycle(null)
    val coroutineScope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Warden Portal",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            coroutineScope.launch {
                                app.repository.logout()
                                navController.navigate(Routes.PORTAL_SELECTION) {
                                    popUpTo(0) { inclusive = true }
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Logout,
                            contentDescription = "Log Out",
                            tint = DangerRed
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            RoleHeroBadge(
                icon = Icons.Default.Group,
                iconTint = Color(0xFFD97706),
                containerColor = Color(0xFFFEF3C7),
                badgeIcon = Icons.Default.Security,
                badgeTint = Color(0xFFD97706),
                badgeSize = 100.dp
            )

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = currentUser?.name ?: "Campus Warden",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = currentUser?.email ?: "",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!currentUser?.hostelName.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                ) {
                    Text(
                        text = "Assigned Hostel: ${currentUser?.hostelName}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Informational status card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = CircleShape,
                            color = SuccessGreen.copy(alpha = 0.15f),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = SuccessGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Warden Session Active",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Role: WARDEN (Verified)",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "Welcome to HostelCare Warden Portal. Your account provisioning and Warden credentials have been securely verified. The full Warden management dashboard (complaint triage, staff assignment, and escalation oversight) will be activated in Step 3.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))

            OutlinedButton(
                onClick = {
                    coroutineScope.launch {
                        app.repository.logout()
                        navController.navigate(Routes.PORTAL_SELECTION) {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp).height(50.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = DangerRed)
            ) {
                Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Log Out", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

