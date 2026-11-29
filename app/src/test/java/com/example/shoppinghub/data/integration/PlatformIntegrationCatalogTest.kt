package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.ShoppingPlatform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlatformIntegrationCatalogTest {
    @Test
    fun catalogCoversEveryPlatformExactlyOnce() {
        assertEquals(ShoppingPlatform.syncablePlatforms.toSet(), PlatformIntegrationCatalog.all.map { it.platform }.toSet())
        assertEquals(ShoppingPlatform.syncablePlatforms.size, PlatformIntegrationCatalog.all.size)
    }

    @Test
    fun taobaoIsTheOnlyPlatformWithDocumentedBuyerOrderApi() {
        val documented = PlatformIntegrationCatalog.all
            .filter { it.buyerOrderAccess == BuyerOrderAccess.DOCUMENTED }
            .map { it.platform }

        assertEquals(listOf(ShoppingPlatform.TAOBAO), documented)
    }

    @Test
    fun registryDoesNotTreatMissingConnectorAsConnected() {
        val registry = PlatformConnectorRegistry(emptyList())

        assertNull(registry.connectorFor(ShoppingPlatform.TAOBAO))
        assertEquals(emptySet<ShoppingPlatform>(), registry.registeredPlatforms())
    }
}
