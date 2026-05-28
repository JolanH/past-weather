package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.api.GeminiClient
import com.example.data.api.GeocodingResult
import com.example.data.api.WeatherResponse
import com.example.data.db.AppDatabase
import com.example.data.db.CityEntity
import com.example.data.repository.WeatherRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

sealed interface WeatherState {
    object Idle : WeatherState
    object Loading : WeatherState
    data class Success(
        val rawResponse: WeatherResponse,
        val dayTrends: List<DayTrend>,
        val overallMaxTemp: Double,
        val overallMinTemp: Double
    ) : WeatherState
    data class Error(val message: String) : WeatherState
}

sealed interface AiState {
    object Idle : AiState
    object Loading : AiState
    data class Success(val insight: String) : AiState
    data class Error(val message: String) : AiState
}

data class HourReading(
    val timeIso: String,
    val timeLabel: String,
    val dateLabel: String,
    val temp: Double,
    val humidity: Int,
    val windSpeed: Double,
    val weatherCode: Int,
    val relativeHourIndex: Int
)

data class DayTrend(
    val dateLabel: String,
    val dayOfWeek: String,
    val minTemp: Double,
    val maxTemp: Double,
    val avgTemp: Double,
    val rainIconCode: Int,
    val readings: List<HourReading>
)

class WeatherViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: WeatherRepository

    init {
        val database = AppDatabase.getDatabase(application)
        repository = WeatherRepository(database.weatherDao())
    }

    val storedCities: StateFlow<List<CityEntity>> = repository.storedCities
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _selectedCity = MutableStateFlow<CityEntity?>(null)
    val selectedCity: StateFlow<CityEntity?> = _selectedCity.asStateFlow()

    private val _weatherState = MutableStateFlow<WeatherState>(WeatherState.Idle)
    val weatherState: StateFlow<WeatherState> = _weatherState.asStateFlow()

    private val _aiState = MutableStateFlow<AiState>(AiState.Idle)
    val aiState: StateFlow<AiState> = _aiState.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchResults = MutableStateFlow<List<GeocodingResult>>(emptyList())
    val searchResults: StateFlow<List<GeocodingResult>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _searchError = MutableStateFlow<String?>(null)
    val searchError: StateFlow<String?> = _searchError.asStateFlow()

    private val _selectedDayIndex = MutableStateFlow(0)
    val selectedDayIndex: StateFlow<Int> = _selectedDayIndex.asStateFlow()

    private val _selectedHourReading = MutableStateFlow<HourReading?>(null)
    val selectedHourReading: StateFlow<HourReading?> = _selectedHourReading.asStateFlow()

    init {
        viewModelScope.launch {
            // Ensure some default cities are loaded
            repository.ensureDefaultCities()
            
            // Auto-select last selected city, or first favorite city (or first stored city)
            val cities = repository.storedCities.first()
            if (cities.isNotEmpty()) {
                val prefs = getApplication<Application>().getSharedPreferences("weather_widget_prefs", Context.MODE_PRIVATE)
                val savedCityId = prefs.getLong("selected_city_id", -1L)
                val savedCity = cities.find { it.id == savedCityId }
                val defaultSel = savedCity ?: (cities.find { it.isFavorite } ?: cities.first())
                selectCity(defaultSel)
            }
        }
    }

    fun selectCity(city: CityEntity) {
        _selectedCity.value = city
        _aiState.value = AiState.Idle
        _selectedDayIndex.value = 0
        _selectedHourReading.value = null

        // Save selection to SharedPreferences for App Widget
        val prefs = getApplication<Application>().getSharedPreferences("weather_widget_prefs", Context.MODE_PRIVATE)
        prefs.edit().putLong("selected_city_id", city.id).apply()

        // Sync and refresh the Widget
        val intent = Intent("com.example.widget.ACTION_REFRESH_WIDGET").apply {
            component = android.content.ComponentName(getApplication(), com.example.widget.WeatherWidgetProvider::class.java)
        }
        getApplication<Application>().sendBroadcast(intent)

        fetchWeather(city, forceRefresh = false)
    }

    fun refreshWeather() {
        val city = _selectedCity.value
        if (city != null) {
            _aiState.value = AiState.Idle
            fetchWeather(city, forceRefresh = true)
        }
    }

    private fun fetchWeather(city: CityEntity, forceRefresh: Boolean) {
        viewModelScope.launch {
            _weatherState.value = WeatherState.Loading
            try {
                val response = withContext(Dispatchers.IO) {
                    repository.getWeatherData(city, forceRefresh)
                }
                val dayTrends = withContext(Dispatchers.Default) {
                    parseWeatherResponse(response)
                }
                
                val temps = response.hourly.temperatures
                val overallMax = temps.maxOrNull() ?: 0.0
                val overallMin = temps.minOrNull() ?: 0.0

                _weatherState.value = WeatherState.Success(
                    rawResponse = response,
                    dayTrends = dayTrends,
                    overallMaxTemp = overallMax,
                    overallMinTemp = overallMin
                )
                
                // Select first reading of current day initially
                val firstDay = dayTrends.firstOrNull()
                _selectedHourReading.value = firstDay?.readings?.find { it.relativeHourIndex == 14 } 
                    ?: firstDay?.readings?.firstOrNull()

                // Keep widget in perfect synchronization
                val widgetIntent = Intent("com.example.widget.ACTION_REFRESH_WIDGET").apply {
                    component = android.content.ComponentName(getApplication(), com.example.widget.WeatherWidgetProvider::class.java)
                }
                getApplication<Application>().sendBroadcast(widgetIntent)

            } catch (e: java.net.UnknownHostException) {
                _weatherState.value = WeatherState.Error("Network is disconnected. Check your connection or load cached results.")
            } catch (e: Exception) {
                _weatherState.value = WeatherState.Error(e.localizedMessage ?: "Unknown weather fetch issue")
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        if (query.length < 2) {
            _searchResults.value = emptyList()
            _searchError.value = null
            return
        }
        performSearch(query)
    }

    private fun performSearch(query: String) {
        viewModelScope.launch {
            _isSearching.value = true
            _searchError.value = null
            try {
                val results = repository.searchCity(query)
                _searchResults.value = results
                if (results.isEmpty()) {
                    _searchError.value = "No places found for '$query'"
                }
            } catch (e: Exception) {
                _searchError.value = "Error searching location: ${e.localizedMessage ?: e.message}"
            } finally {
                _isSearching.value = false
            }
        }
    }

    fun addNewCity(result: GeocodingResult) {
        viewModelScope.launch {
            val isFirst = repository.storedCities.first().isEmpty()
            val newCity = CityEntity(
                id = result.id,
                name = result.name,
                latitude = result.latitude,
                longitude = result.longitude,
                country = result.country ?: "Unknown",
                admin1 = result.admin1,
                isFavorite = isFirst, // auto-favorite the first added city
                displayOrder = System.currentTimeMillis().toInt()
            )
            repository.addCity(newCity)
            _searchQuery.value = ""
            _searchResults.value = emptyList()
            selectCity(newCity)
        }
    }

    fun deleteCity(cityId: Long) {
        viewModelScope.launch {
            repository.deleteCity(cityId)
            val currentSelected = _selectedCity.value
            if (currentSelected?.id == cityId) {
                val remaining = repository.storedCities.first()
                if (remaining.isNotEmpty()) {
                    selectCity(remaining.first())
                } else {
                    _selectedCity.value = null
                    _weatherState.value = WeatherState.Idle
                }
            }
        }
    }

    fun toggleFavorite(city: CityEntity) {
        viewModelScope.launch {
            val updated = city.copy(isFavorite = !city.isFavorite)
            repository.updateCity(updated)
            // If we updated current, mirror it
            if (_selectedCity.value?.id == city.id) {
                _selectedCity.value = updated
            }
        }
    }

    fun selectDay(index: Int) {
        _selectedDayIndex.value = index
        val state = _weatherState.value
        if (state is WeatherState.Success) {
            val day = state.dayTrends.getOrNull(index)
            if (day != null) {
                // Select 14:00 (mid afternoon) or first index
                _selectedHourReading.value = day.readings.find { it.relativeHourIndex == 14 } 
                    ?: day.readings.firstOrNull()
            }
        }
    }

    fun selectHour(reading: HourReading) {
        _selectedHourReading.value = reading
    }

    fun generateAiTrendInsight(trends: List<DayTrend>) {
        val city = _selectedCity.value ?: return
        viewModelScope.launch {
            _aiState.value = AiState.Loading
            
            val prompt = buildString {
                append("Analyze the raw weather trend data for ")
                append(city.name)
                append(", ")
                append(city.country)
                append(" over the last 7 days. Here are the daily summary temperatures (min/max):\n")
                for (day in trends) {
                    append("- ")
                    append(day.dateLabel)
                    append(" (")
                    append(day.dayOfWeek)
                    append("): Min: ")
                    append(String.format("%.1f", day.minTemp))
                    append("°C, Max: ")
                    append(String.format("%.1f", day.maxTemp))
                    append("°C, Avg: ")
                    append(String.format("%.1f", day.avgTemp))
                    append("°C\n")
                }
                append("\nPlease summarize when the transition of temperatures occurred (peaks or valleys), how humidity & wind affected the feel (general overview), and suggest 2-3 tailored activities or outfit preparations based on this weather. Write beautiful, concise paragraphs. Keep descriptions highly colorful and interactive.")
            }

            val insight = GeminiClient.analyzeTrends(prompt)
            _aiState.value = AiState.Success(insight)
        }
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
}
