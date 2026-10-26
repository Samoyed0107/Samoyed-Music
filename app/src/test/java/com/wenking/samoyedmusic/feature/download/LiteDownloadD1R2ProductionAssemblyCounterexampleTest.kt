package com.wenking.samoyedmusic.feature.download

import android.app.Application
import androidx.lifecycle.ViewModelStore
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntimes
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Reads the real production object graph only; never requests a Provider source or login. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LiteDownloadD1R2ProductionAssemblyCounterexampleTest {
    @Test
    fun productionLiteDownloadAuthorityMustCaptureLiteNamespaceRuntime() {
        val app: Application = RuntimeEnvironment.getApplication()
        val store = ViewModelStore()
        val viewModel = ProductionDownloadRootViewModel(app)
        store.put("independent-d1-r2-assembly", viewModel)
        try {
            val authority = field(viewModel, "liteDownloadAuthority")
            val availabilityClosure = field(authority, "availability")
            val capturedRuntime = availabilityClosure.javaClass.declaredFields
                .single { ProductionAuthRuntime::class.java.isAssignableFrom(it.type) }
                .apply { isAccessible = true }
                .get(availabilityClosure)
            assertSame(
                "Lite Download authority must read the independent Lite account/session runtime",
                ProductionAuthRuntimes.production(app).lite,
                capturedRuntime,
            )
        } finally {
            store.clear()
        }
    }

    private fun field(owner: Any, name: String): Any = requireNotNull(owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }
        .get(owner))
}
