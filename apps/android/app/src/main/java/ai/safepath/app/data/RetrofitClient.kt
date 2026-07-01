package ai.safepath.app.data

import ai.safepath.app.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Lazily-built Retrofit instance pointing at the Spring backend (`BuildConfig.API_BASE_URL`,
 * default `http://10.0.2.2:8080/api/v1/` for the emulator).
 *
 * Kept as a simple object for the hackathon; a DI graph (Hilt) can replace it later
 * without touching call sites, since consumers only depend on [SafePathApi].
 */
object RetrofitClient {

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        // BODY in debug only — keeps request/response payloads out of release logs.
        level = if (BuildConfig.DEBUG) {
            HttpLoggingInterceptor.Level.BODY
        } else {
            HttpLoggingInterceptor.Level.NONE
        }
    }

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(loggingInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl(BuildConfig.API_BASE_URL)
        .client(okHttpClient)
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    val api: SafePathApi by lazy { retrofit.create(SafePathApi::class.java) }
}
