package com.example.data.repository

import com.example.data.api.NetworkClient
import com.example.data.api.WeatherResponse
import com.example.data.api.GeocodingResult
import com.example.data.db.CityEntity
import com.example.data.db.WeatherCacheEntity
import com.example.data.db.WeatherDao
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import java.util.concurrent.TimeUnit

class WeatherRepository(private val weatherDao: WeatherDao) {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val weatherAdapter = moshi.adapter(WeatherResponse::class.java)

    // Clear cache after 3 hours
    private val cacheDurationMs = TimeUnit.HOURS.toMillis(3)

    val storedCities: Flow<List<CityEntity>> = weatherDao.getAllCities()

    suspend fun ensureDefaultCities() {
        val currentList = storedCities.firstOrNull() ?: emptyList()
        if (currentList.isEmpty()) {
            val defaults = listOf(
                CityEntity(2643743, "London", 51.5074, -0.1278, "United Kingdom", "England", isFavorite = true, displayOrder = 1),
                CityEntity(5128581, "New York", 40.7128, -74.0060, "United States", "New York", isFavorite = true, displayOrder = 2),
                CityEntity(1850147, "Tokyo", 35.6762, 139.6503, "Japan", "Tokyo", isFavorite = true, displayOrder = 3),
                CityEntity(2988507, "Paris", 48.8566, 2.3522, "France", "Île-de-France", isFavorite = false, displayOrder = 4),
                CityEntity(2147714, "Sydney", -33.8688, 151.2093, "Australia", "New South Wales", isFavorite = false, displayOrder = 5)
            )
            for (city in defaults) {
                weatherDao.insertCity(city)
            }
        }
    }

    suspend fun getWeatherData(city: CityEntity, forceRefresh: Boolean = false): WeatherResponse {
        val cache = weatherDao.getWeatherCacheByCityId(city.id)
        val now = System.currentTimeMillis()

        if (!forceRefresh && cache != null && (now - cache.retrievedAt) < cacheDurationMs) {
            val cachedResponse = weatherAdapter.fromJson(cache.hourlyJson)
            if (cachedResponse != null) {
                return cachedResponse
            }
        }

        return try {
            val response = NetworkClient.weatherApi.getWeatherData(
                latitude = city.latitude,
                longitude = city.longitude
            )
            val jsonString = weatherAdapter.toJson(response)
            weatherDao.insertWeatherCache(
                WeatherCacheEntity(
                    cityId = city.id,
                    retrievedAt = now,
                    hourlyJson = jsonString
                )
            )
            response
        } catch (e: Exception) {
            // Offline fallback: if API call fails, return the cached item (even if expired)
            if (cache != null) {
                weatherAdapter.fromJson(cache.hourlyJson) ?: throw e
            } else {
                throw e
            }
        }
    }

    suspend fun searchCity(query: String): List<GeocodingResult> {
        val response = NetworkClient.geocodingApi.searchCity(name = query)
        return response.results ?: emptyList()
    }

    suspend fun addCity(city: CityEntity) {
        weatherDao.insertCity(city)
    }

    suspend fun updateCity(city: CityEntity) {
        weatherDao.updateCity(city)
    }

    suspend fun deleteCity(cityId: Long) {
        weatherDao.deleteCityById(cityId)
        weatherDao.deleteWeatherCacheByCityId(cityId)
    }
}
