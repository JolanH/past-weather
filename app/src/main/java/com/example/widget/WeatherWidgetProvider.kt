package com.example.widget

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import android.widget.RemoteViews
import com.example.R
import com.example.MainActivity
import com.example.data.db.AppDatabase
import com.example.data.db.CityEntity
import com.example.data.db.WeatherCacheEntity
import com.example.data.api.WeatherResponse
import com.example.ui.viewmodel.DayTrend
import com.example.ui.viewmodel.HourReading
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.Date
import kotlin.math.roundToInt

class WeatherWidgetProvider : AppWidgetProvider() {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val weatherAdapter by lazy {
        moshi.adapter(WeatherResponse::class.java)
    }

    companion object {
        const val ACTION_SELECT_DAY = "com.example.widget.ACTION_SELECT_DAY"
        const val ACTION_REFRESH_WIDGET = "com.example.widget.ACTION_REFRESH_WIDGET"
        const val ACTION_PREV_DAY = "com.example.widget.ACTION_PREV_DAY"
        const val ACTION_NEXT_DAY = "com.example.widget.ACTION_NEXT_DAY"
        const val EXTRA_DAY_INDEX = "com.example.widget.EXTRA_DAY_INDEX"
        const val PREFS_NAME = "weather_widget_prefs"
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action
        val appWidgetManager = AppWidgetManager.getInstance(context)

        if (action == ACTION_SELECT_DAY) {
            val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val dayIndex = intent.getIntExtra(EXTRA_DAY_INDEX, 6) // Default to index 6 (Today)

            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putInt("widget_day_index_$appWidgetId", dayIndex).apply()
                
                updateAppWidget(context, appWidgetManager, appWidgetId)
            }
        } else if (action == ACTION_REFRESH_WIDGET) {
            val thisWidget = ComponentName(context, WeatherWidgetProvider::class.java)
            val allWidgetIds = appWidgetManager.getAppWidgetIds(thisWidget)
            for (appWidgetId in allWidgetIds) {
                updateAppWidget(context, appWidgetManager, appWidgetId)
            }
        } else if (action == ACTION_PREV_DAY || action == ACTION_NEXT_DAY) {
            val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                CoroutineScope(Dispatchers.IO).launch {
                    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val database = AppDatabase.getDatabase(context)
                    val weatherDao = database.weatherDao()
                    val selectedCityId = prefs.getLong("selected_city_id", -1L)
                    val cities = weatherDao.getAllCities().first()
                    val city = cities.find { it.id == selectedCityId } ?: cities.find { it.isFavorite } ?: cities.firstOrNull()

                    if (city != null) {
                        val weatherCache = weatherDao.getWeatherCacheByCityId(city.id)
                        if (weatherCache != null) {
                            val weatherResponse = weatherAdapter.fromJson(weatherCache.hourlyJson)
                            if (weatherResponse != null) {
                                val dayTrends = parseWeatherResponse(weatherResponse)
                                val count = dayTrends.size
                                if (count > 0) {
                                    val current = prefs.getInt("widget_day_index_$appWidgetId", count - 1)
                                    val newIndex = if (action == ACTION_PREV_DAY) {
                                        if (current > 0) current - 1 else count - 1
                                    } else {
                                        if (current < count - 1) current + 1 else 0
                                    }
                                    prefs.edit().putInt("widget_day_index_$appWidgetId", newIndex).apply()
                                }
                            }
                        }
                    }

                    withContext(Dispatchers.Main) {
                        updateAppWidget(context, appWidgetManager, appWidgetId)
                    }
                }
            }
        }
    }

    private fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
        val views = RemoteViews(context.packageName, R.layout.weather_widget_layout)

        // Handle clicking widget header/empty area to open MainActivity
        val appIntent = Intent(context, MainActivity::class.java)
        val appPendingIntent = PendingIntent.getActivity(
            context,
            appWidgetId,
            appIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_header, appPendingIntent)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val database = AppDatabase.getDatabase(context)
                val weatherDao = database.weatherDao()

                // Read selected city ID from SharedPreferences
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val selectedCityId = prefs.getLong("selected_city_id", -1L)

                // Get stored cities
                val cities = weatherDao.getAllCities().first()
                if (cities.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        showErrorState(views, "No Cities Saved", "Open the app to add cities")
                        appWidgetManager.updateAppWidget(appWidgetId, views)
                    }
                    return@launch
                }

                // Match selected or find fallback
                val city = cities.find { it.id == selectedCityId } ?: cities.find { it.isFavorite } ?: cities.first()
                val weatherCache = weatherDao.getWeatherCacheByCityId(city.id)

                if (weatherCache == null) {
                    withContext(Dispatchers.Main) {
                        showLoadingState(views, city.name, "No Cached Weather", "Open app to retrieve")
                        appWidgetManager.updateAppWidget(appWidgetId, views)
                    }
                    return@launch
                }

                val weatherResponse = weatherAdapter.fromJson(weatherCache.hourlyJson)
                if (weatherResponse == null) {
                    withContext(Dispatchers.Main) {
                        showErrorState(views, city.name, "Data corruption error")
                        appWidgetManager.updateAppWidget(appWidgetId, views)
                    }
                    return@launch
                }

                // Process weather response to DayTrends
                val dayTrends = parseWeatherResponse(weatherResponse)
                if (dayTrends.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        showErrorState(views, city.name, "No trends analyzed")
                        appWidgetManager.updateAppWidget(appWidgetId, views)
                    }
                    return@launch
                }

                // Ensure selected index is in bounds. Default to 6 (Yesterday/Today region)
                val savedDayIndex = prefs.getInt("widget_day_index_$appWidgetId", dayTrends.size - 1)
                val selectedDayIndex = if (savedDayIndex < dayTrends.size) savedDayIndex else dayTrends.size - 1
                val activeTrend = dayTrends[selectedDayIndex]

                withContext(Dispatchers.Main) {
                    // 1. Populate Header info
                    views.setTextViewText(R.id.widget_city_name, city.name)
                    
                    val relativeIndex = dayTrends.size - 1 - selectedDayIndex
                    val relativeText = when (relativeIndex) {
                        0 -> "Today"
                        1 -> "Yesterday"
                        else -> "$relativeIndex days ago"
                    }
                    views.setTextViewText(R.id.widget_date_label, "${activeTrend.dateLabel} ($relativeText)")
                    views.setTextViewText(R.id.widget_current_temp, "${activeTrend.avgTemp.roundToInt()}°")
                    views.setTextViewText(R.id.widget_weather_desc, "${activeTrend.minTemp.roundToInt()}° / ${activeTrend.maxTemp.roundToInt()}°")

                    // 2. Clear and Render Day Selection Bar (7 Columns)
                    renderDayBar(context, views, dayTrends, selectedDayIndex, appWidgetId)

                    // 3. Render Custom Temperature Curve for active trend
                    val sampledHours = sampleHourReadings(activeTrend.readings)
                    val curveBitmap = drawTempCurve(context, 480, 180, sampledHours)
                    views.setImageViewBitmap(R.id.widget_temp_curve, curveBitmap)

                    // 4. Bind Left/Right Navigation Arrows for modifying active day
                    val prevIntent = Intent(context, WeatherWidgetProvider::class.java).apply {
                        action = ACTION_PREV_DAY
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        data = Uri.parse("widget://prev_day/$appWidgetId")
                    }
                    val prevPendingIntent = PendingIntent.getBroadcast(
                        context,
                        appWidgetId * 100 + 1,
                        prevIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_btn_prev, prevPendingIntent)

                    val nextIntent = Intent(context, WeatherWidgetProvider::class.java).apply {
                        action = ACTION_NEXT_DAY
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        data = Uri.parse("widget://next_day/$appWidgetId")
                    }
                    val nextPendingIntent = PendingIntent.getBroadcast(
                        context,
                        appWidgetId * 100 + 2,
                        nextIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_btn_next, nextPendingIntent)

                    // Update widget
                    appWidgetManager.updateAppWidget(appWidgetId, views)
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    showErrorState(views, "Error Loading", e.localizedMessage ?: "Unknown query error")
                    appWidgetManager.updateAppWidget(appWidgetId, views)
                }
            }
        }
    }

    private fun sampleHourReadings(readings: List<HourReading>): List<HourReading> {
        val targets = listOf(0, 3, 6, 9, 12, 15, 18, 21)
        return targets.mapNotNull { hour ->
            readings.find { it.relativeHourIndex == hour } ?: readings.getOrNull(hour)
        }
    }

    private fun renderDayBar(
        context: Context,
        views: RemoteViews,
        dayTrends: List<DayTrend>,
        selectedDayIndex: Int,
        appWidgetId: Int
    ) {
        val count = dayTrends.size
        for (i in 0 until 7) {
            val dayIndex = if (i < count) i else -1
            
            val containerId = when (i) {
                0 -> R.id.widget_day_container_0
                1 -> R.id.widget_day_container_1
                2 -> R.id.widget_day_container_2
                3 -> R.id.widget_day_container_3
                4 -> R.id.widget_day_container_4
                5 -> R.id.widget_day_container_5
                else -> R.id.widget_day_container_6
            }
            val nameId = when (i) {
                0 -> R.id.widget_day_name_0
                1 -> R.id.widget_day_name_1
                2 -> R.id.widget_day_name_2
                3 -> R.id.widget_day_name_3
                4 -> R.id.widget_day_name_4
                5 -> R.id.widget_day_name_5
                else -> R.id.widget_day_name_6
            }
            val tempId = when (i) {
                0 -> R.id.widget_day_temp_0
                1 -> R.id.widget_day_temp_1
                2 -> R.id.widget_day_temp_2
                3 -> R.id.widget_day_temp_3
                4 -> R.id.widget_day_temp_4
                5 -> R.id.widget_day_temp_5
                else -> R.id.widget_day_temp_6
            }

            if (dayIndex >= 0) {
                val day = dayTrends[dayIndex]
                val isSelected = dayIndex == selectedDayIndex

                // Use relative descriptors to make minimalist letters
                val relativeIndex = count - 1 - dayIndex
                val miniLabel = when (relativeIndex) {
                    0 -> "Tdy"
                    1 -> "Yst"
                    else -> day.dayOfWeek.take(3)
                }

                views.setTextViewText(nameId, miniLabel)
                views.setTextViewText(tempId, "${day.maxTemp.roundToInt()}°")

                if (isSelected) {
                    views.setInt(containerId, "setBackgroundResource", R.drawable.widget_day_selected)
                    views.setTextColor(nameId, Color.WHITE)
                    views.setTextColor(tempId, Color.parseColor("#E6FFFFFF"))
                } else {
                    views.setInt(containerId, "setBackgroundResource", R.drawable.widget_day_normal)
                    views.setTextColor(nameId, Color.parseColor("#CCFFFFFF"))
                    views.setTextColor(tempId, Color.parseColor("#99FFFFFF"))
                }

                // Add PendingIntent for Clicking this day
                val selectIntent = Intent(context, WeatherWidgetProvider::class.java).apply {
                    action = ACTION_SELECT_DAY
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    putExtra(EXTRA_DAY_INDEX, dayIndex)
                    // Unique URI makes the intents distinguishable by OS
                    data = Uri.parse("widget://day_select/$appWidgetId/$dayIndex")
                }
                
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    appWidgetId * 10 + dayIndex,
                    selectIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(containerId, pendingIntent)
            }
        }
    }

    private fun showErrorState(views: RemoteViews, title: String, message: String) {
        views.setTextViewText(R.id.widget_city_name, title)
        views.setTextViewText(R.id.widget_date_label, message)
        views.setTextViewText(R.id.widget_current_temp, "--°")
        views.setTextViewText(R.id.widget_weather_desc, "")
    }

    private fun showLoadingState(views: RemoteViews, city: String, stateText: String, hintText: String) {
        views.setTextViewText(R.id.widget_city_name, city)
        views.setTextViewText(R.id.widget_date_label, "$stateText - $hintText")
        views.setTextViewText(R.id.widget_current_temp, "--°")
        views.setTextViewText(R.id.widget_weather_desc, "")
    }

    private fun parseWeatherResponse(response: WeatherResponse): List<DayTrend> {
        val hourly = response.hourly
        val count = hourly.time.size
        val list = mutableListOf<HourReading>()

        for (i in 0 until count) {
            val timeIso = hourly.time[i]
            val temp = hourly.temperatures.getOrNull(i) ?: 0.0
            val humidity = hourly.humidities?.getOrNull(i)?.toInt() ?: 0
            val windSpeed = hourly.windSpeeds?.getOrNull(i) ?: 0.0
            val code = hourly.weatherCodes?.getOrNull(i) ?: 0

            val timeParts = timeIso.split("T")
            val timeLabel = if (timeParts.size > 1) {
                timeParts[1]
            } else {
                "00:00"
            }

            val dateLabel = if (timeParts.isNotEmpty()) {
                val rawDate = timeParts[0]
                try {
                    val inputFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                    val outputFormatter = SimpleDateFormat("EEE, MMM d", Locale.getDefault())
                    val date = inputFormatter.parse(rawDate)
                    if (date != null) outputFormatter.format(date) else rawDate
                } catch (e: Exception) {
                    rawDate
                }
            } else {
                ""
            }

            list.add(
                HourReading(
                    timeIso = timeIso,
                    timeLabel = timeLabel,
                    dateLabel = dateLabel,
                    temp = temp,
                    humidity = humidity,
                    windSpeed = windSpeed,
                    weatherCode = code,
                    relativeHourIndex = i % 24
                )
            )
        }

        val dayTrends = mutableListOf<DayTrend>()
        val numDays = count / 24
        for (d in 0 until numDays) {
            val slice = list.subList(d * 24, (d + 1) * 24)
            val temperatures = slice.map { it.temp }
            val minTemp = temperatures.minOrNull() ?: 0.0
            val maxTemp = temperatures.maxOrNull() ?: 0.0
            val avgTemp = temperatures.average()

            val firstReading = slice.firstOrNull()
            val dateLabel = firstReading?.dateLabel ?: "Day ${d + 1}"

            val rawDate = firstReading?.timeIso?.split("T")?.getOrNull(0) ?: ""
            val dayOfWeek = try {
                val inputFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                val outputFormatter = SimpleDateFormat("EEEE", Locale.getDefault())
                val date = inputFormatter.parse(rawDate)
                if (date != null) outputFormatter.format(date) else "Day ${d + 1}"
            } catch (e: Exception) {
                "Day ${d + 1}"
            }

            val dayCode = slice.getOrNull(14)?.weatherCode ?: slice.getOrNull(12)?.weatherCode ?: 0

            dayTrends.add(
                DayTrend(
                    dateLabel = dateLabel,
                    dayOfWeek = dayOfWeek,
                    minTemp = minTemp,
                    maxTemp = maxTemp,
                    avgTemp = avgTemp,
                    rainIconCode = dayCode,
                    readings = slice.toList()
                )
            )
        }
        return dayTrends
    }

    private fun drawTempCurve(context: Context, width: Int, height: Int, readings: List<HourReading>): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        if (readings.isEmpty()) return bitmap

        val count = readings.size
        val temps = readings.map { it.temp }
        var minTemp = temps.minOrNull() ?: 0.0
        var maxTemp = temps.maxOrNull() ?: 10.0

        // Prevent flatline divide by zero
        if (maxTemp == minTemp) {
            maxTemp += 2.0
            minTemp -= 2.0
        }

        // Space layout boundaries
        val paddingLeft = 45f
        val paddingRight = 45f
        val paddingTop = 45f
        val paddingBottom = 40f

        val drawWidth = width - paddingLeft - paddingRight
        val drawHeight = height - paddingTop - paddingBottom

        val points = ArrayList<Pair<Float, Float>>()
        for (i in 0 until count) {
            val x = paddingLeft + i * (drawWidth / (count - 1))
            val ratio = (temps[i] - minTemp) / (maxTemp - minTemp)
            val y = paddingTop + drawHeight - (ratio * drawHeight).toFloat()
            points.add(Pair(x, y))
        }

        // Draw Ambient Bottom Gradient Area
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        
        val fillPath = Path()
        if (points.isNotEmpty()) {
            fillPath.moveTo(points[0].first, points[0].second)
            for (i in 1 until points.size) {
                fillPath.lineTo(points[i].first, points[i].second)
            }
            // Close path down to bottom line
            fillPath.lineTo(points.last().first, height.toFloat() - paddingBottom + 5f)
            fillPath.lineTo(points.first().first, height.toFloat() - paddingBottom + 5f)
            fillPath.close()

            val gradient = LinearGradient(
                0f, paddingTop, 
                0f, height.toFloat() - paddingBottom, 
                Color.parseColor("#443A7DFF"), // Translucent Accent Blue
                Color.parseColor("#00121520"), // Fades to zero
                Shader.TileMode.CLAMP
            )
            fillPaint.shader = gradient
            canvas.drawPath(fillPath, fillPaint)
        }

        // Draw Line Stroke on top of gradient
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF3A7DFF")
            strokeWidth = 6f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        val linePath = Path()
        if (points.isNotEmpty()) {
            linePath.moveTo(points[0].first, points[0].second)
            for (i in 1 until points.size) {
                linePath.lineTo(points[i].first, points[i].second)
            }
            canvas.drawPath(linePath, linePaint)
        }

        // Draw premium labels & nodes
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 21f
            textAlign = Paint.Align.CENTER
            style = Paint.Style.FILL
        }

        val hourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#80FFFFFF")
            textSize = 17f
            textAlign = Paint.Align.CENTER
            style = Paint.Style.FILL
        }

        val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF3A7DFF")
            style = Paint.Style.FILL
        }

        val innerNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        for (i in 0 until count) {
            val (x, y) = points[i]
            val reading = readings[i]

            // Glow core node indicators
            canvas.drawCircle(x, y, 7f, nodePaint)
            canvas.drawCircle(x, y, 3.5f, innerNodePaint)

            // Draw temperature label string above node
            canvas.drawText("${reading.temp.roundToInt()}°", x, y - 16f, textPaint)

            // Draw hour labels gracefully spaced
            val isFirst = i == 0
            val isLast = i == count - 1
            val isEven = i % 2 == 0
            if (isFirst || isLast || isEven) {
                val label = when (reading.relativeHourIndex) {
                    0 -> "00h"
                    12 -> "12h"
                    23, 21, 22 -> "21h"
                    else -> "${reading.relativeHourIndex}h"
                }
                canvas.drawText(label, x, height.toFloat() - 4f, hourPaint)
            }
        }

        return bitmap
    }
}
