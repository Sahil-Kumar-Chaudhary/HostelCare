package com.hostelcare.app.ui.screens.auth

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hostelcare.app.R

/**
 * Common background scaffold providing faithful top-left organic curved waves,
 * bottom campus skyline silhouette, and layered bottom waves matching the HostelCare design system.
 */
@Composable
fun AuthScreenScaffold(
    isDark: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxWithConstraintsScope.() -> Unit
) {
    val bgGradient = if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF090E17),
                Color(0xFF0F1A30),
                Color(0xFF131E35)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color(0xFFFFFFFF),
                Color(0xFFF7FAFD),
                Color(0xFFF1F6FE)
            )
        )
    }

    val entranceAnim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entranceAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing)
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(bgGradient)
    ) {
        val screenHeight = maxHeight
        val isCompactScreen = screenHeight < 680.dp

        // Layer 1: Top-Left Organic Curved Waves Canvas
        AuthTopLeftWavesCanvas(
            isDark = isDark,
            entranceAlpha = entranceAnim.value,
            modifier = Modifier.fillMaxSize()
        )

        // Layer 2: Campus Skyline Silhouette at bottom
        val skylineOffsetBottom = if (isCompactScreen) 24.dp else 36.dp
        Image(
            painter = painterResource(id = R.drawable.hostel_splash_skyline),
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = skylineOffsetBottom)
                .alpha((if (isDark) 0.32f else 0.85f) * entranceAnim.value),
            colorFilter = if (isDark) ColorFilter.tint(Color(0xFF60A5FA), BlendMode.SrcIn) else null,
            contentScale = ContentScale.FillWidth
        )

        // Layer 3: Layered Bottom Waves Canvas
        AuthBottomWavesCanvas(
            isDark = isDark,
            entranceAlpha = entranceAnim.value,
            modifier = Modifier.fillMaxSize()
        )

        // Layer 4: Screen Interactive Content
        content()
    }
}

/**
 * Top-left decorative organic curved waves matching the splash screen architecture
 */
@Composable
private fun AuthTopLeftWavesCanvas(
    isDark: Boolean,
    entranceAlpha: Float,
    modifier: Modifier = Modifier
) {
    val outerColor = if (isDark) Color(0xFF3B82F6).copy(alpha = 0.25f) else Color(0xFF2563EB).copy(alpha = 0.35f)
    val innerColor1 = if (isDark) Color(0xFF2563EB) else Color(0xFF1D6EE5)
    val innerColor2 = if (isDark) Color(0xFF1D4ED8) else Color(0xFF0E52BE)

    Canvas(modifier = modifier.graphicsLayer { alpha = entranceAlpha }) {
        val w = size.width
        val h = size.height

        // Outer wave
        val outerPath = Path().apply {
            moveTo(0f, 0f)
            lineTo(w * 0.42f, 0f)
            cubicTo(
                w * 0.28f, h * 0.04f,
                w * 0.08f, h * 0.13f,
                0f, h * 0.16f
            )
            close()
        }
        drawPath(outerPath, color = outerColor)

        // Inner wave
        val innerPath = Path().apply {
            moveTo(0f, 0f)
            lineTo(w * 0.27f, 0f)
            cubicTo(
                w * 0.16f, h * 0.025f,
                w * 0.04f, h * 0.075f,
                0f, h * 0.11f
            )
            close()
        }
        drawPath(
            innerPath,
            brush = Brush.linearGradient(
                colors = listOf(innerColor1, innerColor2),
                start = Offset.Zero,
                end = Offset(w * 0.27f, h * 0.11f)
            )
        )
    }
}

/**
 * Bottom layered decorative blue waves with subtle glowing contour highlight
 */
@Composable
private fun AuthBottomWavesCanvas(
    isDark: Boolean,
    entranceAlpha: Float,
    modifier: Modifier = Modifier
) {
    val backWaveColor = if (isDark) Color(0xFF1E40AF).copy(alpha = 0.45f) else Color(0xFF38BDF8).copy(alpha = 0.35f)
    val frontWaveColors = if (isDark) {
        listOf(Color(0xFF1E3A8A), Color(0xFF0F172A))
    } else {
        listOf(Color(0xFF1D6EE5), Color(0xFF0B4BB8))
    }
    val rimColor = if (isDark) Color(0xFF38BDF8).copy(alpha = 0.35f) else Color(0xFF93C5FD).copy(alpha = 0.50f)

    Canvas(modifier = modifier.graphicsLayer { alpha = entranceAlpha }) {
        val w = size.width
        val h = size.height

        // Back wave
        val backPath = Path().apply {
            moveTo(0f, h)
            lineTo(0f, h * 0.90f)
            cubicTo(
                w * 0.35f, h * 0.96f,
                w * 0.70f, h * 0.88f,
                w, h * 0.83f
            )
            lineTo(w, h)
            close()
        }
        drawPath(backPath, color = backWaveColor)

        // Front wave
        val frontPath = Path().apply {
            moveTo(0f, h)
            lineTo(0f, h * 0.94f)
            cubicTo(
                w * 0.32f, h * 0.985f,
                w * 0.68f, h * 0.93f,
                w, h * 0.86f
            )
            lineTo(w, h)
            close()
        }
        drawPath(
            frontPath,
            brush = Brush.verticalGradient(
                colors = frontWaveColors,
                startY = h * 0.86f,
                endY = h
            )
        )

        // Subtle glowing rim on front wave
        val rimPath = Path().apply {
            moveTo(0f, h * 0.94f)
            cubicTo(
                w * 0.32f, h * 0.985f,
                w * 0.68f, h * 0.93f,
                w, h * 0.86f
            )
        }
        drawPath(
            rimPath,
            color = rimColor,
            style = Stroke(width = 1.5.dp.toPx())
        )
    }
}

/**
 * Top action pill button for Portal Selection ("? About App") and Login screens ("⊞ Switch Portal")
 */
@Composable
fun AuthTopBarPillButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val pillBg = if (isDark) Color(0xFF1E293B) else Color.White
    val pillBorder = if (isDark) Color(0xFF334155) else Color(0xFFE2E8F0)
    val pillPrimary = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF)

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = pillBg,
        border = BorderStroke(1.dp, pillBorder),
        shadowElevation = 1.5.dp,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = pillPrimary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                color = pillPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Hero section for Login screens featuring a circular colored container with primary icon,
 * optional badge badge, dual-tone typography, subtitle, and accent horizontal pill.
 */
@Composable
fun AuthRoleHeroHeader(
    prefixTitle: String,
    accentTitle: String = "Login",
    subtitle: String,
    heroIcon: ImageVector,
    heroIconTint: Color,
    heroContainerColor: Color,
    badgeIcon: ImageVector? = null,
    badgeIconTint: Color? = null,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    heroSize: Dp = 96.dp
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Hero Avatar
        Box(
            modifier = Modifier
                .size(heroSize)
                .clip(CircleShape)
                .background(heroContainerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = heroIcon,
                contentDescription = null,
                tint = heroIconTint,
                modifier = Modifier.size((heroSize.value * 0.48f).dp)
            )

            // Optional bottom-right badge
            if (badgeIcon != null && badgeIconTint != null) {
                val badgeSize = (heroSize.value * 0.30f).dp
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-2).dp, y = (-2).dp)
                        .size(badgeSize)
                        .clip(CircleShape)
                        .background(if (isDark) Color(0xFF1E293B) else Color.White)
                        .border(1.dp, if (isDark) Color(0xFF334155) else Color(0xFFE2E8F0), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = badgeIcon,
                        contentDescription = null,
                        tint = badgeIconTint,
                        modifier = Modifier.size((badgeSize.value * 0.58f).dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Dual-tone headline
        Text(
            text = buildAnnotatedString {
                withStyle(
                    SpanStyle(
                        color = if (isDark) Color(0xFFF8FAFC) else Color(0xFF101828),
                        fontWeight = FontWeight.Bold,
                        fontSize = 26.sp,
                        letterSpacing = (-0.4).sp
                    )
                ) {
                    append(prefixTitle)
                    append(" ")
                }
                withStyle(
                    SpanStyle(
                        color = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF),
                        fontWeight = FontWeight.Bold,
                        fontSize = 26.sp,
                        letterSpacing = (-0.4).sp
                    )
                ) {
                    append(accentTitle)
                }
            },
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Subtitle
        Text(
            text = subtitle,
            fontSize = 13.5.sp,
            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085),
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
            modifier = Modifier.padding(horizontal = 12.dp)
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Subtle accent pill
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(if (isDark) Color(0xFF334155) else Color(0xFFCBD5E1))
        )
    }
}

/**
 * Modern input field with rounded corners, custom leading icon, password toggle, and theme support
 */
@Composable
fun AuthInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    leadingIcon: ImageVector,
    isPassword: Boolean = false,
    isDark: Boolean = false,
    modifier: Modifier = Modifier
) {
    var passwordVisible by remember { mutableStateOf(false) }

    val containerColor = if (isDark) Color(0xFF1E293B) else Color.White
    val textColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF101828)
    val placeholderColor = if (isDark) Color(0xFF64748B) else Color(0xFF98A2B3)
    val outlineColor = if (isDark) Color(0xFF334155) else Color(0xFFD0D5DD)
    val focusedBorderColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF)
    val iconTint = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085)

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = {
            Text(
                text = placeholder,
                color = placeholderColor,
                fontSize = 14.5.sp
            )
        },
        leadingIcon = {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        },
        trailingIcon = if (isPassword) {
            {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        contentDescription = if (passwordVisible) "Hide password" else "Show password",
                        tint = iconTint,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        } else null,
        visualTransformation = if (isPassword && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = containerColor,
            unfocusedContainerColor = containerColor,
            focusedTextColor = textColor,
            unfocusedTextColor = textColor,
            focusedBorderColor = focusedBorderColor,
            unfocusedBorderColor = outlineColor,
            cursorColor = focusedBorderColor
        ),
        singleLine = true
    )
}

/**
 * Full-width blue gradient primary action button
 */
@Composable
fun AuthPrimaryButton(
    text: String = "Log In",
    onClick: () -> Unit,
    isLoading: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val gradientColors = if (isDark) {
        listOf(Color(0xFF2563EB), Color(0xFF1D4ED8))
    } else {
        listOf(Color(0xFF155EEF), Color(0xFF0D47A1))
    }

    Surface(
        onClick = { if (!isLoading) onClick() },
        enabled = !isLoading,
        shape = RoundedCornerShape(12.dp),
        color = Color.Transparent,
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .shadow(elevation = 3.dp, shape = RoundedCornerShape(12.dp))
            .background(
                brush = Brush.horizontalGradient(gradientColors),
                shape = RoundedCornerShape(12.dp)
            )
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp
                )
            } else {
                Text(
                    text = text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    letterSpacing = 0.2.sp
                )
            }
        }
    }
}

/**
 * Administrative information card for Chief Warden and Maintenance Staff login screens
 */
@Composable
fun AuthNoticeCard(
    title: String,
    message: String,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val cardBg = if (isDark) Color(0xFF1E293B) else Color(0xFFEFF6FF)
    val cardBorder = if (isDark) Color(0xFF334155) else Color(0xFFDBEAFE)
    val infoIconTint = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF)
    val titleColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF101828)
    val messageColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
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
                    .background(infoIconTint),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = titleColor,
                    lineHeight = 18.sp
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = message,
                    fontSize = 12.sp,
                    color = messageColor,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

/**
 * Registration shortcut card for Student Login screen
 */
@Composable
fun AuthRegistrationCard(
    title: String = "New to HostelCare?",
    subtitle: String = "Create your student account",
    onClick: () -> Unit,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val cardBg = if (isDark) Color(0xFF1E293B) else Color.White
    val cardBorder = if (isDark) Color(0xFF334155) else Color(0xFFE4E7EC)
    val iconContainerBg = if (isDark) Color(0xFF1E3A8A).copy(alpha = 0.4f) else Color(0xFFEFF4FF)
    val iconTint = if (isDark) Color(0xFF38BDF8) else Color(0xFF155EEF)
    val titleColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF101828)
    val subtitleColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085)

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        shadowElevation = 1.5.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconContainerBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Security,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = titleColor
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.5.sp,
                    color = subtitleColor
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = if (isDark) Color(0xFF64748B) else Color(0xFF98A2B3),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Premium interactive role card on Portal Selection screen with distinct colored left indicator line
 */
@Composable
fun PortalSelectionOptionCard(
    title: String,
    description: String,
    icon: ImageVector,
    accentColor: Color,
    iconContainerColor: Color,
    onClick: () -> Unit,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val cardBg = if (isDark) Color(0xFF1E293B) else Color.White
    val cardBorder = if (isDark) Color(0xFF334155) else Color(0xFFE4E7EC)
    val titleColor = if (isDark) Color(0xFFF8FAFC) else Color(0xFF101828)
    val descriptionColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF667085)

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        shadowElevation = 1.5.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Distinct left accent indicator bar
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(68.dp)
                    .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                    .background(accentColor)
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Icon Container
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(iconContainerColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                // Title & Description
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = titleColor
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = description,
                        fontSize = 12.5.sp,
                        color = descriptionColor,
                        lineHeight = 16.sp
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                // Chevron Arrow
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = if (isDark) Color(0xFF64748B) else Color(0xFF98A2B3),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
