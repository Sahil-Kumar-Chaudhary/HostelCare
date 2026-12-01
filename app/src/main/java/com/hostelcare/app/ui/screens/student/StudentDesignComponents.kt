package com.hostelcare.app.ui.screens.student

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hostelcare.app.data.model.Complaint
import com.hostelcare.app.data.model.ComplaintStatus
import com.hostelcare.app.data.model.SyncStatus
import com.hostelcare.app.data.remote.InAppNotificationItem
import com.hostelcare.app.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Design System Colors for Student Portal
val StudentPrimaryBlue = Color(0xFF1455D9)
val StudentDarkNavy = Color(0xFF14213D)
val StudentSecondaryText = Color(0xFF64748B)
val StudentLightBg = Color(0xFFF4F8FF)
val StudentCardLight = Color(0xFFFFFFFF)
val StudentBorderLight = Color(0xFFE2E8F0)
val StudentInfoCardBg = Color(0xFFF0F6FE)
val StudentInfoCardBorder = Color(0xFFD6E4FA)

val StudentSuccessGreen = Color(0xFF16A36A)
val StudentWarningAmber = Color(0xFFF59E0B)
val StudentDangerRed = Color(0xFFDC4545)

/**
 * Top background wave decoration for Student Portal screens (Dashboard and Profile).
 */
@Composable
fun StudentTopWaveAccent(
    modifier: Modifier = Modifier,
    height: Dp = 130.dp,
    isDark: Boolean = ThemeManager.isDarkMode.collectAsStateWithLifecycle().value
) {
    val waveColor1 = if (isDark) Color(0xFF162544).copy(alpha = 0.5f) else Color(0xFFE3EDFD).copy(alpha = 0.7f)
    val waveColor2 = if (isDark) Color(0xFF1D3560).copy(alpha = 0.35f) else Color(0xFFCBE0FC).copy(alpha = 0.45f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val w = size.width
        val h = size.height

        // Outer wave
        val path1 = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w, h * 0.4f)
            cubicTo(
                w * 0.75f, h * 0.85f,
                w * 0.35f, h * 0.25f,
                0f, h * 0.75f
            )
            close()
        }
        drawPath(path1, waveColor2)

        // Inner soft wave
        val path2 = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w, h * 0.25f)
            cubicTo(
                w * 0.65f, h * 0.65f,
                w * 0.25f, h * 0.15f,
                0f, h * 0.55f
            )
            close()
        }
        drawPath(path2, waveColor1)
    }
}

/**
 * Vector illustration of a clipboard with checklist and magnifying glass
 * matching the reference image for empty complaint states.
 */
@Composable
fun ComplaintEmptyIllustration(
    modifier: Modifier = Modifier,
    size: Dp = 110.dp,
    isDark: Boolean = ThemeManager.isDarkMode.collectAsStateWithLifecycle().value
) {
    val boardColor = if (isDark) Color(0xFF1E293B) else Color(0xFFE2EAF8)
    val paperColor = if (isDark) Color(0xFF273549) else Color(0xFFFFFFFF)
    val clipColor = StudentPrimaryBlue
    val glassRimColor = StudentPrimaryBlue
    val glassFillColor = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.4f) else Color(0xFFD6E4FA).copy(alpha = 0.6f)
    val lineColor = if (isDark) Color(0xFF475569) else Color(0xFFCBD5E1)
    val checkColor = StudentPrimaryBlue
    val sparkleColor = Color(0xFF60A5FA)

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        // Sparkle / splash marks on left
        drawCircle(
            color = sparkleColor.copy(alpha = 0.5f),
            radius = w * 0.035f,
            center = Offset(w * 0.16f, h * 0.48f)
        )
        drawCircle(
            color = sparkleColor.copy(alpha = 0.4f),
            radius = w * 0.02f,
            center = Offset(w * 0.13f, h * 0.56f)
        )
        // Sparkle marks on right
        drawLine(
            color = sparkleColor,
            start = Offset(w * 0.82f, h * 0.20f),
            end = Offset(w * 0.86f, h * 0.16f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = sparkleColor,
            start = Offset(w * 0.86f, h * 0.26f),
            end = Offset(w * 0.92f, h * 0.26f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )

        // Clipboard Board
        val boardLeft = w * 0.22f
        val boardTop = h * 0.18f
        val boardW = w * 0.54f
        val boardH = h * 0.68f
        val boardRadius = CornerRadius(w * 0.08f, w * 0.08f)
        drawRoundRect(
            color = boardColor,
            topLeft = Offset(boardLeft, boardTop),
            size = Size(boardW, boardH),
            cornerRadius = boardRadius
        )

        // Clip Top
        val clipW = w * 0.24f
        val clipH = h * 0.10f
        drawRoundRect(
            color = clipColor,
            topLeft = Offset(w * 0.37f, h * 0.12f),
            size = Size(clipW, clipH),
            cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
        )
        // Clip inner cutout
        drawCircle(
            color = paperColor,
            radius = w * 0.03f,
            center = Offset(w * 0.49f, h * 0.16f)
        )

        // Paper sheet
        val paperLeft = w * 0.26f
        val paperTop = h * 0.24f
        val paperW = w * 0.46f
        val paperH = h * 0.58f
        drawRoundRect(
            color = paperColor,
            topLeft = Offset(paperLeft, paperTop),
            size = Size(paperW, paperH),
            cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
        )

        // Paper checklist items
        // Row 1
        drawCircle(
            color = checkColor,
            radius = w * 0.022f,
            center = Offset(paperLeft + w * 0.08f, paperTop + h * 0.12f)
        )
        drawLine(
            color = lineColor,
            start = Offset(paperLeft + w * 0.14f, paperTop + h * 0.12f),
            end = Offset(paperLeft + paperW - w * 0.08f, paperTop + h * 0.12f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )

        // Row 2
        drawCircle(
            color = checkColor,
            radius = w * 0.022f,
            center = Offset(paperLeft + w * 0.08f, paperTop + h * 0.24f)
        )
        drawLine(
            color = lineColor,
            start = Offset(paperLeft + w * 0.14f, paperTop + h * 0.24f),
            end = Offset(paperLeft + paperW - w * 0.08f, paperTop + h * 0.24f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )

        // Row 3
        drawCircle(
            color = lineColor,
            radius = w * 0.022f,
            center = Offset(paperLeft + w * 0.08f, paperTop + h * 0.36f)
        )
        drawLine(
            color = lineColor,
            start = Offset(paperLeft + w * 0.14f, paperTop + h * 0.36f),
            end = Offset(paperLeft + paperW - w * 0.16f, paperTop + h * 0.36f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )

        // Magnifying Glass over lower-right
        val glassCenterX = w * 0.62f
        val glassCenterY = h * 0.60f
        val glassRadius = w * 0.16f

        // Glass lens background
        drawCircle(
            color = glassFillColor,
            radius = glassRadius,
            center = Offset(glassCenterX, glassCenterY)
        )
        // Glass rim
        drawCircle(
            color = glassRimColor,
            radius = glassRadius,
            center = Offset(glassCenterX, glassCenterY),
            style = Stroke(width = 6f)
        )
        // Glass handle
        drawLine(
            color = glassRimColor,
            start = Offset(glassCenterX + glassRadius * 0.707f, glassCenterY + glassRadius * 0.707f),
            end = Offset(glassCenterX + glassRadius * 1.6f, glassCenterY + glassRadius * 1.6f),
            strokeWidth = 9f,
            cap = StrokeCap.Round
        )
    }
}

/**
 * Vector illustration of a soft blue ringing bell
 * matching the reference image for empty notification states.
 */
@Composable
fun NotificationEmptyIllustration(
    modifier: Modifier = Modifier,
    size: Dp = 110.dp,
    isDark: Boolean = ThemeManager.isDarkMode.collectAsStateWithLifecycle().value
) {
    val bellGradient = Brush.verticalGradient(
        colors = listOf(
            Color(0xFF60A5FA),
            Color(0xFF2563EB)
        )
    )
    val clapperColor = Color(0xFF1D4ED8)
    val sparkleColor = Color(0xFF60A5FA)
    val waveColor = if (isDark) Color(0xFF3B82F6).copy(alpha = 0.6f) else Color(0xFF93C5FD)

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        // Sound waves on top-left
        val wavePath1 = Path().apply {
            moveTo(w * 0.22f, h * 0.32f)
            cubicTo(
                w * 0.16f, h * 0.40f,
                w * 0.16f, h * 0.50f,
                w * 0.22f, h * 0.58f
            )
        }
        drawPath(wavePath1, waveColor, style = Stroke(width = 4f, cap = StrokeCap.Round))

        // Sound waves on top-right
        val wavePath2 = Path().apply {
            moveTo(w * 0.78f, h * 0.32f)
            cubicTo(
                w * 0.84f, h * 0.40f,
                w * 0.84f, h * 0.50f,
                w * 0.78f, h * 0.58f
            )
        }
        drawPath(wavePath2, waveColor, style = Stroke(width = 4f, cap = StrokeCap.Round))

        // Sparkle lines
        drawLine(
            color = sparkleColor,
            start = Offset(w * 0.24f, h * 0.22f),
            end = Offset(w * 0.18f, h * 0.18f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = sparkleColor,
            start = Offset(w * 0.76f, h * 0.22f),
            end = Offset(w * 0.82f, h * 0.18f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )

        // Bell Top Knob
        drawRoundRect(
            color = Color(0xFF1D4ED8),
            topLeft = Offset(w * 0.46f, h * 0.22f),
            size = Size(w * 0.08f, h * 0.08f),
            cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
        )

        // Bell Body Path
        val bellPath = Path().apply {
            moveTo(w * 0.50f, h * 0.26f)
            // Left curve down to flare
            cubicTo(
                w * 0.35f, h * 0.28f,
                w * 0.30f, h * 0.50f,
                w * 0.24f, h * 0.65f
            )
            // Bottom rim left flare
            lineTo(w * 0.22f, h * 0.69f)
            // Bottom edge
            lineTo(w * 0.78f, h * 0.69f)
            // Right flare up
            lineTo(w * 0.76f, h * 0.65f)
            cubicTo(
                w * 0.70f, h * 0.50f,
                w * 0.65f, h * 0.28f,
                w * 0.50f, h * 0.26f
            )
            close()
        }
        drawPath(bellPath, bellGradient, style = Fill)

        // Bell bottom rim
        drawRoundRect(
            color = Color(0xFF1D4ED8),
            topLeft = Offset(w * 0.20f, h * 0.68f),
            size = Size(w * 0.60f, h * 0.06f),
            cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
        )

        // Clapper at bottom center
        drawCircle(
            color = clapperColor,
            radius = w * 0.065f,
            center = Offset(w * 0.50f, h * 0.76f)
        )
    }
}

/**
 * Reusable Info Notice card at the bottom of screens (e.g. "Track Your Complaints", "Stay Updated").
 */
@Composable
fun StudentInfoNoticeCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val containerBg = if (isDark) Color(0xFF132240) else StudentInfoCardBg
    val borderCol = if (isDark) Color(0xFF1E3A8A) else StudentInfoCardBorder
    val iconCircleBg = if (isDark) Color(0xFF1E3A8A) else Color(0xFFDCEAFE)
    val iconTintCol = if (isDark) Color(0xFF60A5FA) else StudentPrimaryBlue
    val titleCol = if (isDark) Color(0xFFF1F5F9) else StudentDarkNavy
    val subCol = if (isDark) Color(0xFF94A3B8) else StudentSecondaryText

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerBg,
        border = BorderStroke(1.dp, borderCol)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(iconCircleBg, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTintCol,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = titleCol
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = subCol,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

/**
 * Reusable Complaint Card for lists on Student Portal.
 */
@Composable
fun ModernComplaintCard(
    complaint: Complaint,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val accentBlue = if (isDark) Color(0xFF60A5FA) else StudentPrimaryBlue
    val (statusLabel, statusBg, statusFg) = when (complaint.status) {
        ComplaintStatus.RESOLVED -> Triple(
            "Resolved",
            if (isDark) Color(0xFF064E3B) else Color(0xFFDCFCE7),
            if (isDark) Color(0xFF34D399) else StudentSuccessGreen
        )
        ComplaintStatus.SUBMITTED -> Triple(
            "Submitted",
            if (isDark) Color(0xFF78350F) else Color(0xFFFEF3C7),
            if (isDark) Color(0xFFFBBF24) else StudentWarningAmber
        )
        ComplaintStatus.WITHDRAWN -> Triple(
            "Withdrawn",
            if (isDark) Color(0xFF334155) else Color(0xFFF1F5F9),
            if (isDark) Color(0xFF94A3B8) else StudentSecondaryText
        )
        else -> Triple(
            "Active",
            if (isDark) Color(0xFF1E3A8A) else Color(0xFFDBEAFE),
            accentBlue
        )
    }

    val dateFormatted = try {
        SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()).format(Date(complaint.createdAt))
    } catch (e: Exception) {
        ""
    }

    val ticketDisplay = if (complaint.ticketId.isNotBlank()) {
        "#" + complaint.ticketId
    } else {
        "#HC-" + complaint.id.takeLast(6).uppercase()
    }

    val metaSummary = buildList {
        add(complaint.category.name.lowercase().replaceFirstChar { it.uppercase() })
        if (complaint.hostelBlock.isNotBlank()) add("Block ${complaint.hostelBlock}")
        if (complaint.roomNumber.isNotBlank()) add("Room ${complaint.roomNumber}")
    }.joinToString(" • ")

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header Row: Title & Status Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = complaint.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusBg
                ) {
                    Text(
                        text = statusLabel,
                        color = statusFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Subtitle: Ticket ID + Category + Block/Room
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = ticketDisplay,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accentBlue
                )
                Text(
                    text = " • $metaSummary",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            if (complaint.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = complaint.description,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 18.sp
                )
            }

            if (complaint.syncStatus == SyncStatus.FAILED && !complaint.syncError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = complaint.syncError!!,
                    fontSize = 11.sp,
                    color = if (isDark) Color(0xFFFCA5A5) else Color(0xFFDC2626),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Footer: Date, Sync Status Badge, and Details Chevron
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Event,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = dateFormatted,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(8.dp))
                SyncStatusPill(syncStatus = complaint.syncStatus)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "Details",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accentBlue
                )
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = accentBlue,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun SyncStatusPill(
    syncStatus: SyncStatus,
    modifier: Modifier = Modifier
) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val (label, bg, fg, icon) = when (syncStatus) {
        SyncStatus.PENDING -> listOf(
            "Pending Sync",
            if (isDark) Color(0xFF451A03) else Color(0xFFFFFBEB),
            if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309),
            Icons.Default.Schedule
        )
        SyncStatus.SYNCING -> listOf(
            "Syncing",
            if (isDark) Color(0xFF1E3A8A) else Color(0xFFEFF6FF),
            if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8),
            Icons.Default.Sync
        )
        SyncStatus.SYNCED -> listOf(
            "Synced",
            if (isDark) Color(0xFF064E3B) else Color(0xFFF0FDF4),
            if (isDark) Color(0xFF6EE7B7) else Color(0xFF15803D),
            Icons.Default.CloudDone
        )
        SyncStatus.FAILED -> listOf(
            "Sync Failed",
            if (isDark) Color(0xFF7F1D1D) else Color(0xFFFEF2F2),
            if (isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C),
            Icons.Default.ErrorOutline
        )
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = bg as Color
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon as ImageVector,
                contentDescription = null,
                tint = fg as Color,
                modifier = Modifier.size(11.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label as String,
                color = fg,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun PendingSyncStatusBanner(
    pendingCount: Int,
    isOfflineMode: Boolean,
    isSyncing: Boolean,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (pendingCount <= 0) return
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val containerBg = if (isDark) Color(0xFF172554) else Color(0xFFEFF6FF)
    val borderCol = if (isDark) Color(0xFF1D4ED8) else Color(0xFFBFDBFE)
    val tintCol = if (isDark) Color(0xFF93C5FD) else StudentPrimaryBlue
    val textCol = if (isDark) Color(0xFFDBEAFE) else StudentDarkNavy

    val countLabel = "$pendingCount ${if (pendingCount == 1) "complaint" else "complaints"} waiting to sync"
    val subLabel = if (isOfflineMode) {
        "Will upload automatically when internet returns"
    } else {
        "Ready to upload to server"
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = containerBg,
        border = BorderStroke(1.dp, borderCol)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSyncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = tintCol
                )
            } else {
                Icon(
                    imageVector = Icons.Default.CloudUpload,
                    contentDescription = null,
                    tint = tintCol,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = countLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textCol
                )
                Text(
                    text = subLabel,
                    fontSize = 11.sp,
                    color = textCol.copy(alpha = 0.8f)
                )
            }
            if (!isOfflineMode) {
                TextButton(
                    onClick = onSyncNow,
                    enabled = !isSyncing,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isSyncing) "Syncing..." else "Sync Now",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = tintCol
                    )
                }
            }
        }
    }
}

/**
 * Non-intrusive indicator shown when displaying cached Room data offline.
 */
@Composable
fun OfflineReadOnlyBanner(
    modifier: Modifier = Modifier,
    message: String = "Offline mode • Showing cached complaints"
) {
    val isDark by ThemeManager.isDarkMode.collectAsStateWithLifecycle()
    val containerBg = if (isDark) Color(0xFF1E293B) else Color(0xFFFFFBEB)
    val borderCol = if (isDark) Color(0xFF92400E) else Color(0xFFFDE68A)
    val iconTint = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val textCol = if (isDark) Color(0xFFFEF3C7) else Color(0xFF92400E)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = containerBg,
        border = BorderStroke(1.dp, borderCol)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = message,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = textCol
            )
        }
    }
}
