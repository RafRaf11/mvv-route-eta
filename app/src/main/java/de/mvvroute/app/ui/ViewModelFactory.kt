package de.mvvroute.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import de.mvvroute.app.AppContainer
import de.mvvroute.app.MvvRouteApplication

/** A tiny factory for constructor-injected ViewModels, since this app doesn't use a DI framework. */
class SimpleViewModelFactory(private val create: () -> ViewModel) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}

@Composable
fun rememberAppContainer(): AppContainer {
    val app = LocalContext.current.applicationContext as MvvRouteApplication
    return app.container
}

@Composable
inline fun <reified VM : ViewModel> appViewModel(crossinline create: (AppContainer) -> VM): VM {
    val container = rememberAppContainer()
    return viewModel(factory = SimpleViewModelFactory { create(container) })
}
