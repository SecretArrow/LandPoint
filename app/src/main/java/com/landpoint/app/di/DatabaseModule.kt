package com.landpoint.app.di

import android.content.Context
import com.landpoint.app.data.LandRepository
import com.landpoint.app.data.PhotoStore
import com.landpoint.app.data.db.LandDao
import com.landpoint.app.data.db.LandDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * The storage half of the graph (Phase 10, ADR-012): the Room database, its DAO
 * and the repository built on both, in the same shape `AppContainer` used to
 * hand out.
 *
 * `LandDatabase.get` keeps the process-wide instance it has always kept — the
 * singleton guarantee lived in its companion object long before Hilt arrived,
 * and moving it into the graph would change which code builds the database
 * first for no benefit. The provider simply resolves that same instance, so the
 * encryption path (`DatabaseCipher.factoryFor`) and the migration list run
 * exactly as they did before the migration.
 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    /**
     * The land database, process-wide. Resolved lazily on first injection —
     * nothing in [com.landpoint.app.LandPointApp.onCreate] asks for it, so a
     * cold start still does not pay for an open database it may not use.
     */
    @Provides
    @Singleton
    fun landDatabase(@ApplicationContext context: Context): LandDatabase = LandDatabase.get(context)

    @Provides
    @Singleton
    fun landDao(database: LandDatabase): LandDao = database.landDao()

    @Provides
    @Singleton
    fun landRepository(dao: LandDao, photoStore: PhotoStore): LandRepository = LandRepository(dao, photoStore)
}
