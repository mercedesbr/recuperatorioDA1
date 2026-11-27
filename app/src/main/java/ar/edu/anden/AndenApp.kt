package ar.edu.anden

import android.app.Application
import android.content.Context
import com.google.gson.Gson
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

/** Punto de entrada del proceso: dueño de las dependencias de vida larga. */
class AndenApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}

/** Fábrica explícita: cada dependencia se crea una sola vez por proceso. */
class AppContainer(context: Context) {
    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private val api: FleetApi = Retrofit.Builder()
        .baseUrl(BASE_URL)
        .client(okHttp)
        .build()
        .create(FleetApi::class.java)

    private val store = FleetStore(context.applicationContext)

    val fleetRepository = FleetRepository(api, store, Gson())

    private companion object {
        const val BASE_URL = "http://localhost:8765/"
    }
}
