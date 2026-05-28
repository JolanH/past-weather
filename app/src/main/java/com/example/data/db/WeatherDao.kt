package com.example.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WeatherDao {

    @Query("SELECT * FROM cities ORDER BY isFavorite DESC, displayOrder ASC, name ASC")
    fun getAllCities(): Flow<List<CityEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCity(city: CityEntity)

    @Update
    suspend fun updateCity(city: CityEntity)

    @Query("DELETE FROM cities WHERE id = :cityId")
    suspend fun deleteCityById(cityId: Long)

    @Query("SELECT * FROM weather_cache WHERE cityId = :cityId")
    suspend fun getWeatherCacheByCityId(cityId: Long): WeatherCacheEntity?

    @Query("SELECT * FROM weather_cache WHERE cityId = :cityId")
    fun getWeatherCacheByCityIdFlow(cityId: Long): Flow<WeatherCacheEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWeatherCache(cache: WeatherCacheEntity)

    @Query("DELETE FROM weather_cache WHERE cityId = :cityId")
    suspend fun deleteWeatherCacheByCityId(cityId: Long)
}
