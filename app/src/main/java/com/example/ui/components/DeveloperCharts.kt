package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.DailyTrendPoint
import com.example.data.model.StoreApp
import com.example.ui.theme.MoonAskAmber
import com.example.ui.theme.MoonAskBluePrimary
import com.example.ui.theme.MoonAskCyanAccent
import com.example.ui.theme.MoonAskEmerald
import com.example.ui.theme.MoonAskRose

@Composable
fun DeveloperAnalyticsDashboard(
    apps: List<StoreApp>,
    trendPoints: List<DailyTrendPoint>,
    selectedRangeDays: Int,
    onRangeSelected: (Int) -> Unit,
    activeDevicesCount: Int = 0,
    modifier: Modifier = Modifier
) {
    val totalInstallStarted = apps.sumOf { it.installStarted }
    val totalInstallCompleted = apps.sumOf { it.installCompleted }.coerceAtLeast(trendPoints.sumOf { it.installs }.toLong())
    val totalUniqueInstalls = apps.sumOf { it.uniqueInstallsCount }
    val conversionPercent = if (totalInstallStarted > 0L) {
        (totalInstallCompleted.toDouble() / totalInstallStarted.toDouble()) * 100.0
    } else 0.0
    val conversionText = if (totalInstallStarted > 0L) {
        "${String.format(java.util.Locale.US, "%.1f", conversionPercent)}%"
    } else "0%"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("developer_analytics_dashboard"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Time Filter Selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Performance Dashboard",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Live Firestore install events & RTDB active devices",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(7 to "7D", 30 to "30D", 90 to "90D").forEach { (days, label) ->
                    val isSelected = selectedRangeDays == days
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) MoonAskBluePrimary else Color.Transparent)
                            .clickable { onRangeSelected(days) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // KPI Summary Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Completed Installs Card (Real Firestore installCompleted + uniqueInstallsCount)
            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(MoonAskCyanAccent.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(16.dp))
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MoonAskCyanAccent.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = "$totalUniqueInstalls unique",
                                color = MoonAskCyanAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Completed Installs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$totalInstallCompleted", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold))
                }
            }

            // Install Started & Monetization Status Card
            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(MoonAskEmerald.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.AttachMoney, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(16.dp))
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Text(
                                text = "Free store",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Est. Earnings", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$0.00", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Secondary KPI Row: Live Active Devices (RTDB) & Real Install Conversion
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(MoonAskBluePrimary.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.People, contentDescription = null, tint = MoonAskBluePrimary, modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Active Devices", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$activeDevicesCount online", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }

            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(MoonAskAmber.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = null, tint = MoonAskAmber, modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Install Conversion", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = if (totalInstallStarted > 0L) "$conversionText ($totalInstallStarted taps)" else "0% (0 taps)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = MoonAskAmber
                        )
                    }
                }
            }
        }

        // CHART 1: Daily App Install Trends (Real Firestore installsByDay)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null, tint = MoonAskCyanAccent, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Daily App Install Trends", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Text("${selectedRangeDays}D Live", fontSize = 10.sp, color = MoonAskCyanAccent, fontWeight = FontWeight.SemiBold)
                }

                Spacer(modifier = Modifier.height(14.dp))

                AppInstallTrendCanvasChart(
                    data = trendPoints,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                )
            }
        }

        // CHART 2: Per-App Real Conversion & Funnel Summary
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.ShowChart, contentDescription = null, tint = MoonAskEmerald, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("App Install Funnel Breakdown", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Text("${apps.size} apps", fontSize = 10.sp, color = MoonAskEmerald, fontWeight = FontWeight.SemiBold)
                }
                if (apps.isEmpty()) {
                    Text(
                        text = "No apps uploaded under your developer account yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    apps.forEach { app ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = app.name,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${app.installStarted} taps • ${app.installCompleted} installed • ${app.uniqueInstallsCount} unique",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AppInstallTrendCanvasChart(
    data: List<DailyTrendPoint>,
    modifier: Modifier = Modifier
) {
    if (data.isEmpty() || data.all { it.installs == 0 }) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "No completed installs recorded in this range yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    var selectedIndex by remember { mutableIntStateOf(-1) }
    val maxInstall = (data.maxOfOrNull { it.installs } ?: 1).coerceAtLeast(1)

    Column(modifier = modifier) {
        if (selectedIndex in data.indices) {
            val point = data[selectedIndex]
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MoonAskCyanAccent.copy(alpha = 0.15f),
                border = androidx.compose.foundation.BorderStroke(1.dp, MoonAskCyanAccent.copy(alpha = 0.4f)),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 6.dp)
            ) {
                Text(
                    text = "${point.dateFormatted}: ${point.installs} installs • ${point.activeUsers} active devices",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MoonAskCyanAccent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(data) {
                    detectTapGestures { offset ->
                        val itemWidth = size.width / (data.size.coerceAtLeast(1))
                        val idx = (offset.x / itemWidth).toInt().coerceIn(0, data.size - 1)
                        selectedIndex = idx
                    }
                }
        ) {
            val w = size.width
            val h = size.height - 24.dp.toPx()
            val stepX = w / (data.size - 1).coerceAtLeast(1)

            // Draw horizontal guide lines
            val gridLines = 3
            for (g in 0..gridLines) {
                val y = h * (g.toFloat() / gridLines)
                drawLine(
                    color = Color.Gray.copy(alpha = 0.15f),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // Build path for smooth curve
            val path = Path()
            val fillPath = Path()

            data.forEachIndexed { i, point ->
                val x = i * stepX
                val normalizedY = 1f - (point.installs.toFloat() / maxInstall.toFloat())
                val y = (normalizedY * h).coerceIn(4f, h - 4f)

                if (i == 0) {
                    path.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    val prevX = (i - 1) * stepX
                    val prevNormY = 1f - (data[i - 1].installs.toFloat() / maxInstall.toFloat())
                    val prevY = (prevNormY * h).coerceIn(4f, h - 4f)
                    val cx = (prevX + x) / 2f
                    path.cubicTo(cx, prevY, cx, y, x, y)
                    fillPath.cubicTo(cx, prevY, cx, y, x, y)
                }
            }

            fillPath.lineTo(w, h)
            fillPath.close()

            // Draw gradient area under the curve
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(MoonAskCyanAccent.copy(alpha = 0.35f), MoonAskCyanAccent.copy(alpha = 0.02f)),
                    startY = 0f,
                    endY = h
                )
            )

            // Draw stroke line
            drawPath(
                path = path,
                color = MoonAskCyanAccent,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )

            // Draw data points
            data.forEachIndexed { i, point ->
                val x = i * stepX
                val normalizedY = 1f - (point.installs.toFloat() / maxInstall.toFloat())
                val y = (normalizedY * h).coerceIn(4f, h - 4f)

                drawCircle(
                    color = Color.White,
                    radius = 3.dp.toPx(),
                    center = Offset(x, y)
                )
                drawCircle(
                    color = MoonAskCyanAccent,
                    radius = 2.dp.toPx(),
                    center = Offset(x, y)
                )
            }
        }
    }
}

@Composable
fun AppEarningsTrendCanvasChart(
    data: List<DailyTrendPoint>,
    modifier: Modifier = Modifier
) {
    if (data.isEmpty()) return

    val maxEarn = (data.maxOfOrNull { it.earningsUsd } ?: 50.0).coerceAtLeast(10.0)

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height - 20.dp.toPx()
        val barCount = data.size
        val barSpacing = 6.dp.toPx()
        val totalSpacing = barSpacing * (barCount + 1)
        val barWidth = ((w - totalSpacing) / barCount).coerceAtLeast(8f)

        data.forEachIndexed { i, point ->
            val x = barSpacing + i * (barWidth + barSpacing)
            val barHeight = (point.earningsUsd / maxEarn).toFloat() * h
            val y = h - barHeight

            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(MoonAskEmerald, MoonAskEmerald.copy(alpha = 0.4f)),
                    startY = y,
                    endY = h
                ),
                topLeft = Offset(x, y),
                size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx(), 4.dp.toPx())
            )
        }
    }
}
