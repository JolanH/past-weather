package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.viewmodel.DayTrend
import com.example.ui.viewmodel.HourReading

data class WeatherCodeInfo(
    val emoji: String,
    val description: String,
    val color: Color
)

fun getWeatherCodeInfo(code: Int): WeatherCodeInfo {
    return when (code) {
        0 -> WeatherCodeInfo("☀️", "Clear Sky", Color(0xFFFFB300))
        1 -> WeatherCodeInfo("🌤️", "Mainly Clear", Color(0xFFFFC107))
        2 -> WeatherCodeInfo("⛅", "Partly Cloudy", Color(0xFF90A4AE))
        3 -> WeatherCodeInfo("☁️", "Overcast", Color(0xFF78909C))
        45, 48 -> WeatherCodeInfo("🌫️", "Foggy", Color(0xFFB0BEC5))
        51, 53, 55 -> WeatherCodeInfo("🌧️", "Drizzle", Color(0xFF4FC3F7))
        56, 57 -> WeatherCodeInfo("🥶", "Freezing Drizzle", Color(0xFF81D4FA))
        61 -> WeatherCodeInfo("🌦️", "Light Rain", Color(0xFF29B6F6))
        63 -> WeatherCodeInfo("🌧️", "Moderate Rain", Color(0xFF039BE5))
        65 -> WeatherCodeInfo("🌧️", "Heavy Rain", Color(0xFF0277BD))
        66, 67 -> WeatherCodeInfo("🌨️", "Freezing Rain", Color(0xFF4DD0E1))
        71 -> WeatherCodeInfo("🌨️", "Light Snow", Color(0xFFE0F7FA))
        73 -> WeatherCodeInfo("❄️", "Moderate Snow", Color(0xFFB2EBF2))
        75 -> WeatherCodeInfo("❄️", "Heavy Snow", Color(0xFF80DEEA))
        77 -> WeatherCodeInfo("🌨️", "Snow Grains", Color(0xFFB2DFDB))
        80, 81, 82 -> WeatherCodeInfo("🌦️", "Rain Showers", Color(0xFF4FC3F7))
        85, 86 -> WeatherCodeInfo("❄️", "Snow Showers", Color(0xFF80DEEA))
        95 -> WeatherCodeInfo("⛈️", "Thunderstorm", Color(0xFFAB47BC))
        96, 99 -> WeatherCodeInfo("⛈️", "Severe Thunderstorm", Color(0xFF8E24AA))
        else -> WeatherCodeInfo("🌡️", "Normal", Color(0xFFFFB300))
    }
}

@Composable
fun InteractiveWeeklyLineChart(
    dayTrends: List<DayTrend>,
    selectedDayIndex: Int,
    onDaySelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (dayTrends.isEmpty()) return

    val primaryColor = MaterialTheme.colorScheme.primary
    val labelColorStr = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val highTempColor = Color(0xFFFF7043)
    val lowTempColor = Color(0xFF42A5F5)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val density = LocalDensity.current
    val densityFactor = density.density

    // Precalculate text sizes to avoid Composable invocations inside DrawScope
    val dayLabelTextSize = 12 * densityFactor
    val emojiSize = 16 * densityFactor
    val tempLabelSize = 11 * densityFactor

    val margin = with(density) { 32.dp.toPx() }
    val textMargin = with(density) { 16.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(240.dp)
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.15f),
                shape = RoundedCornerShape(24.dp)
            )
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)), RoundedCornerShape(24.dp))
            .padding(top = 16.dp, bottom = 12.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(dayTrends) {
                    detectTapGestures { offset ->
                        val itemWidth = size.width.toFloat() / dayTrends.size
                        val clickedIndex = if (itemWidth > 0f) {
                            (offset.x / itemWidth).toInt().coerceIn(0, dayTrends.size - 1)
                        } else {
                            0
                        }
                        onDaySelected(clickedIndex)
                    }
                }
        ) {
            val width = size.width
            val height = size.height
            val numDays = dayTrends.size
            val itemWidth = width / numDays

            val allMax = dayTrends.map { it.maxTemp }
            val allMin = dayTrends.map { it.minTemp }
            val absoluteMax = (allMax.maxOrNull() ?: 30.0) + 2.0
            val absoluteMin = (allMin.minOrNull() ?: 0.0) - 2.0
            val tempRange = if (absoluteMax - absoluteMin == 0.0) 1.0 else (absoluteMax - absoluteMin)

            fun tempToY(temp: Double): Float {
                val ratio = (temp - absoluteMin) / tempRange
                return (height - margin - (ratio * (height - 2 * margin))).toFloat()
            }

            // Draw grid vertical lines & daily names
            for (i in 0 until numDays) {
                val x = i * itemWidth + itemWidth / 2f
                
                // Draw vertical grid
                drawLine(
                    color = if (i == selectedDayIndex) primaryColor.copy(alpha = 0.3f) else gridColor,
                    start = Offset(x, 10f),
                    end = Offset(x, height - margin),
                    strokeWidth = if (i == selectedDayIndex) 2f else 1f
                )

                // Draw day initials (e.g., "Mon")
                val label = dayTrends[i].dateLabel.substringBefore(",")
                drawContext.canvas.nativeCanvas.drawText(
                    label,
                    x,
                    height - 10f,
                    android.graphics.Paint().apply {
                        color = labelColorStr
                        textSize = dayLabelTextSize
                        textAlign = android.graphics.Paint.Align.CENTER
                        typeface = if (i == selectedDayIndex) {
                            android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                        } else {
                            android.graphics.Typeface.DEFAULT
                        }
                    }
                )
            }

            // Draw Temperature Range Shaded Envelope Band
            val bandPath = Path()
            for (i in 0 until numDays) {
                val x = i * itemWidth + itemWidth / 2f
                val yHigh = tempToY(dayTrends[i].maxTemp)
                if (i == 0) bandPath.moveTo(x, yHigh) else bandPath.lineTo(x, yHigh)
            }
            for (i in numDays - 1 downTo 0) {
                val x = i * itemWidth + itemWidth / 2f
                val yLow = tempToY(dayTrends[i].minTemp)
                bandPath.lineTo(x, yLow)
            }
            bandPath.close()

            drawPath(
                path = bandPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        highTempColor.copy(alpha = 0.15f),
                        lowTempColor.copy(alpha = 0.15f)
                    )
                )
            )

            // Draw HIGH Temperature line & nodes
            val maxLinePath = Path()
            for (i in 0 until numDays) {
                val x = i * itemWidth + itemWidth / 2f
                val y = tempToY(dayTrends[i].maxTemp)
                if (i == 0) maxLinePath.moveTo(x, y) else maxLinePath.lineTo(x, y)
            }
            drawPath(
                path = maxLinePath,
                color = highTempColor,
                style = Stroke(width = 6f)
            )

            // Draw LOW Temperature line & nodes
            val minLinePath = Path()
            for (i in 0 until numDays) {
                val x = i * itemWidth + itemWidth / 2f
                val y = tempToY(dayTrends[i].minTemp)
                if (i == 0) minLinePath.moveTo(x, y) else minLinePath.lineTo(x, y)
            }
            drawPath(
                path = minLinePath,
                color = lowTempColor,
                style = Stroke(width = 6f)
            )

            // Draw Nodes & Values on top
            for (i in 0 until numDays) {
                val x = i * itemWidth + itemWidth / 2f
                val yHigh = tempToY(dayTrends[i].maxTemp)
                val yLow = tempToY(dayTrends[i].minTemp)

                val info = getWeatherCodeInfo(dayTrends[i].rainIconCode)

                // Draw weather emojis along average temp height
                val yIcon = tempToY((dayTrends[i].maxTemp + dayTrends[i].minTemp) / 2.0)
                drawContext.canvas.nativeCanvas.drawText(
                    info.emoji,
                    x,
                    yIcon + 6f, // Centering adjustments
                    android.graphics.Paint().apply {
                        textSize = emojiSize
                        textAlign = android.graphics.Paint.Align.CENTER
                    }
                )

                // High Temperature Node Anchor
                drawCircle(
                    color = if (i == selectedDayIndex) primaryColor else highTempColor,
                    radius = if (i == selectedDayIndex) 12f else 8f,
                    center = Offset(x, yHigh)
                )
                if (i == selectedDayIndex) {
                    drawCircle(
                        color = Color.White,
                        radius = 6f,
                        center = Offset(x, yHigh)
                    )
                }

                // High value label
                drawContext.canvas.nativeCanvas.drawText(
                    "${dayTrends[i].maxTemp.toInt()}°",
                    x,
                    yHigh - textMargin,
                    android.graphics.Paint().apply {
                        color = labelColorStr
                        textSize = tempLabelSize
                        textAlign = android.graphics.Paint.Align.CENTER
                        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                    }
                )

                // Low Temperature Node Anchor
                drawCircle(
                    color = if (i == selectedDayIndex) primaryColor else lowTempColor,
                    radius = if (i == selectedDayIndex) 12f else 8f,
                    center = Offset(x, yLow)
                )
                if (i == selectedDayIndex) {
                    drawCircle(
                        color = Color.White,
                        radius = 6f,
                        center = Offset(x, yLow)
                    )
                }

                // Low value label
                drawContext.canvas.nativeCanvas.drawText(
                    "${dayTrends[i].minTemp.toInt()}°",
                    x,
                    yLow + textMargin + 6f,
                    android.graphics.Paint().apply {
                        color = labelColorStr
                        textSize = tempLabelSize
                        textAlign = android.graphics.Paint.Align.CENTER
                        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                    }
                )
            }
        }
    }
}

@Composable
fun InteractiveHourlyBarChart(
    readings: List<HourReading>,
    selectedReading: HourReading?,
    onHourSelected: (HourReading) -> Unit,
    modifier: Modifier = Modifier
) {
    if (readings.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.15f))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)), RoundedCornerShape(24.dp))
            .padding(vertical = 16.dp)
    ) {
        Text(
            text = "Hourly Split (24 Hours)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
        )

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(readings) { item ->
                val info = getWeatherCodeInfo(item.weatherCode)
                val isSelected = selectedReading?.timeIso == item.timeIso

                Column(
                    modifier = Modifier
                        .width(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            else Color.Transparent
                        )
                        .border(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            RoundedCornerShape(16.dp)
                        )
                        .clickable { onHourSelected(item) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Time Label (strip trailing minutes if needed, e.g. "08:00" -> "08h")
                    val shortHour = item.timeLabel.substringBefore(":")
                    Text(
                        text = "${shortHour}h",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    // Emoji indicator
                    Text(
                        text = info.emoji,
                        fontSize = 20.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    // Temperature display
                    Text(
                        text = "${item.temp.toInt()}°",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // Interactive progress dot representation
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary 
                                else MaterialTheme.colorScheme.outlineVariant
                            )
                    )
                }
            }
        }
    }
}

@Composable
fun DailySelectorComponent(
    dayTrends: List<DayTrend>,
    selectedDayIndex: Int,
    onDaySelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (dayTrends.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Select Historical Past Day (Last 7 Days)",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(
            text = "Tap any day of the previous week to browse its temperature timelines.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 4.dp)
        ) {
            items(dayTrends.size) { index ->
                val day = dayTrends[index]
                val isSelected = index == selectedDayIndex
                val info = getWeatherCodeInfo(day.rainIconCode)

                // Relative descriptive label to clearly identify past vs today
                val relativeIndex = dayTrends.size - 1 - index
                val relativeLabel = when (relativeIndex) {
                    0 -> "Today"
                    1 -> "Yesterday"
                    else -> "${relativeIndex}d ago"
                }

                Card(
                    modifier = Modifier
                        .width(96.dp)
                        .clickable { onDaySelected(index) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.15f)
                        }
                    ),
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.18f)
                    ),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = relativeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 2.dp)
                        )

                        Text(
                            text = day.dayOfWeek.take(3),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        
                        Text(
                            text = info.emoji,
                            fontSize = 24.sp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )

                        Text(
                            text = "${day.maxTemp.toInt()}° / ${day.minTemp.toInt()}°",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun InteractiveHourlyLineChart(
    readings: List<HourReading>,
    selectedReading: HourReading?,
    onHourSelected: (HourReading) -> Unit,
    modifier: Modifier = Modifier
) {
    if (readings.isEmpty()) return

    val primaryColor = MaterialTheme.colorScheme.primary
    val labelColorStr = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val lineColor = Color(0xFFFF7043) // Warm orange line for hourly temperatures
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val density = LocalDensity.current
    val densityFactor = density.density

    // Precalculate text sizes to avoid Composable invocations inside DrawScope
    val timeLabelTextSize = 10 * densityFactor
    val tempLabelSize = 11 * densityFactor

    val margin = with(density) { 32.dp.toPx() }
    val textMargin = with(density) { 14.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(260.dp)
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.18f),
                shape = RoundedCornerShape(24.dp)
            )
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)), RoundedCornerShape(24.dp))
            .padding(top = 16.dp, bottom = 12.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(readings) {
                    detectTapGestures { offset ->
                        val itemWidth = size.width.toFloat() / readings.size
                        val clickedIndex = if (itemWidth > 0f) {
                            (offset.x / itemWidth).toInt().coerceIn(0, readings.size - 1)
                        } else {
                            0
                        }
                        onHourSelected(readings[clickedIndex])
                    }
                }
        ) {
            val width = size.width
            val height = size.height
            val numHours = readings.size
            val itemWidth = width / numHours

            val allTemps = readings.map { it.temp }
            val absoluteMax = (allTemps.maxOrNull() ?: 30.0) + 1.5
            val absoluteMin = (allTemps.minOrNull() ?: 0.0) - 1.5
            val tempRange = if (absoluteMax - absoluteMin == 0.0) 1.0 else (absoluteMax - absoluteMin)

            fun tempToY(temp: Double): Float {
                val ratio = (temp - absoluteMin) / tempRange
                return (height - margin - (ratio * (height - 2 * margin))).toFloat()
            }

            // Find selected reading index
            val selectedIndex = readings.indexOfFirst { it.timeIso == selectedReading?.timeIso }.let { if (it == -1) 0 else it }

            // Draw vertical grid lines & hour labels (only major hours or every 3 hours to avoid clashing)
            for (i in 0 until numHours) {
                val x = i * itemWidth + itemWidth / 2f
                
                // We draw vertical grid if it is selected or every 3rd hour
                val isMajorHour = i % 3 == 0 || i == selectedIndex
                if (isMajorHour) {
                    drawLine(
                        color = if (i == selectedIndex) primaryColor.copy(alpha = 0.4f) else gridColor.copy(alpha = 0.2f),
                        start = Offset(x, 10f),
                        end = Offset(x, height - margin),
                        strokeWidth = if (i == selectedIndex) 2f else 1f
                    )
                }

                // Draw hour labels: e.g., "00h", "03h", etc., plus the selected hour
                if (i % 3 == 0 || i == selectedIndex) {
                    val labelHour = readings[i].timeLabel.substringBefore(":")
                    val label = "${labelHour}h"
                    drawContext.canvas.nativeCanvas.drawText(
                        label,
                        x,
                        height - 10f,
                        android.graphics.Paint().apply {
                            color = labelColorStr
                            textSize = timeLabelTextSize
                            textAlign = android.graphics.Paint.Align.CENTER
                            typeface = if (i == selectedIndex) {
                                android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                            } else {
                                android.graphics.Typeface.DEFAULT
                            }
                        }
                    )
                }
            }

            // Draw Temperature Range Shaded area under the line
            val areaPath = Path()
            for (i in 0 until numHours) {
                val x = i * itemWidth + itemWidth / 2f
                val y = tempToY(readings[i].temp)
                if (i == 0) {
                    areaPath.moveTo(x, y)
                } else {
                    areaPath.lineTo(x, y)
                }
            }
            // Close path to the bottom margin line to form a filled polygon
            areaPath.lineTo((numHours - 1) * itemWidth + itemWidth / 2f, height - margin)
            areaPath.lineTo(itemWidth / 2f, height - margin)
            areaPath.close()

            drawPath(
                path = areaPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        lineColor.copy(alpha = 0.35f),
                        lineColor.copy(alpha = 0.0f)
                    )
                )
            )

            // Draw continuous temperature line
            val linePath = Path()
            for (i in 0 until numHours) {
                val x = i * itemWidth + itemWidth / 2f
                val y = tempToY(readings[i].temp)
                if (i == 0) {
                    linePath.moveTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                }
            }
            drawPath(
                path = linePath,
                color = lineColor,
                style = Stroke(width = 6f)
            )

            // Draw Nodes & Values
            for (i in 0 until numHours) {
                val x = i * itemWidth + itemWidth / 2f
                val y = tempToY(readings[i].temp)

                // Only draw a node circle if it is selected, or if we want soft background dots
                if (i == selectedIndex) {
                    // Selected Anchor ring
                    drawCircle(
                        color = lineColor,
                        radius = 12f,
                        center = Offset(x, y)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 6f,
                        center = Offset(x, y)
                    )

                    // Draw the temperature label above the selected node
                    drawContext.canvas.nativeCanvas.drawText(
                        "${readings[i].temp.toInt()}°",
                        x,
                        y - textMargin,
                        android.graphics.Paint().apply {
                            color = labelColorStr
                            textSize = tempLabelSize
                            textAlign = android.graphics.Paint.Align.CENTER
                            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                        }
                    )
                } else {
                    // Soft tiny node dots for other hours so the user can easily see interactive node spots
                    if (i % 3 == 0) {
                        drawCircle(
                            color = lineColor.copy(alpha = 0.6f),
                            radius = 4f,
                            center = Offset(x, y)
                        )
                    }
                }
            }
        }
    }
}
