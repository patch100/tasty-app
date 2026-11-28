package dev.tasty

import android.app.Application
import android.content.Context
import dev.tasty.ai.Describer
import dev.tasty.data.ImageStore
import dev.tasty.data.LibraryRepository
import dev.tasty.data.Settings
import dev.tasty.data.TastyDatabase
import dev.tasty.session.SessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class TastyApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Hand-rolled DI: one of everything, app-scoped. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = Settings(context)
    val images = ImageStore(context)
    private val db = TastyDatabase.build(context)

    val describer: Describer = Describer({ repository }, images, settings, appScope)
    val repository = LibraryRepository(db.dao(), images, onItemSaved = { describer.onItemSaved(it) })
    val session = SessionManager(context, repository, images, settings, appScope)
}

val Context.container: AppContainer get() = (applicationContext as TastyApp).container
