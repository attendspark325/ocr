package ai.scriptum.ocr.di

import ai.scriptum.ocr.BuildConfig
import ai.scriptum.ocr.core.network.AuthInterceptor
import ai.scriptum.ocr.core.network.BaseUrlInterceptor
import ai.scriptum.ocr.core.security.SecureStore
import ai.scriptum.ocr.data.local.AppDatabase
import ai.scriptum.ocr.data.local.DocumentDao
import ai.scriptum.ocr.data.local.DownloadDao
import ai.scriptum.ocr.data.local.LocalOcrDao
import ai.scriptum.ocr.data.local.UploadDao
import ai.scriptum.ocr.data.remote.ScriptumApi
import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton
    fun json(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        encodeDefaults = true
        isLenient = true
    }

    @Provides @Singleton
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun okHttp(baseUrl: BaseUrlInterceptor, auth: AuthInterceptor): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .addInterceptor(baseUrl)
            .addInterceptor(auth)
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            // Synchronous OCR of large PDFs can take minutes; async jobs return immediately.
            .readTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        if (BuildConfig.DEBUG) {
            builder.addInterceptor(
                HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.BASIC
                    redactHeader("Authorization")
                },
            )
        }
        return builder.build()
    }

    @Provides @Singleton
    fun retrofit(client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl(BaseUrlInterceptor.PLACEHOLDER_BASE)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides @Singleton
    fun api(retrofit: Retrofit): ScriptumApi = retrofit.create(ScriptumApi::class.java)

    @Provides @Singleton
    fun database(@ApplicationContext context: Context, secureStore: SecureStore): AppDatabase {
        System.loadLibrary("sqlcipher")
        return Room.databaseBuilder(context, AppDatabase::class.java, "scriptum.db")
            .openHelperFactory(SupportOpenHelperFactory(secureStore.databasePassphrase()))
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
    }

    @Provides fun documentDao(db: AppDatabase): DocumentDao = db.documents()
    @Provides fun uploadDao(db: AppDatabase): UploadDao = db.uploads()
    @Provides fun downloadDao(db: AppDatabase): DownloadDao = db.downloads()
    @Provides fun localOcrDao(db: AppDatabase): LocalOcrDao = db.localOcr()

    @Provides @Singleton
    fun workManager(@ApplicationContext context: Context): WorkManager = WorkManager.getInstance(context)
}
