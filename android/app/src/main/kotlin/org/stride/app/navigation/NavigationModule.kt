package org.stride.app.navigation

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.components.ActivityRetainedComponent
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.LinkInterceptor

/** Declares the (possibly empty) set of screens contributed by feature modules. */
@Module
@InstallIn(ActivityRetainedComponent::class)
abstract class NavigationModule {
    @Multibinds
    abstract fun entryProviderInstallers(): Set<@JvmSuppressWildcards EntryProviderInstaller>
}

/** Declares the (empty in release builds) set of link interceptors. */
@Module
@InstallIn(SingletonComponent::class)
abstract class LinkModule {
    @Multibinds
    abstract fun linkInterceptors(): Set<@JvmSuppressWildcards LinkInterceptor>
}
