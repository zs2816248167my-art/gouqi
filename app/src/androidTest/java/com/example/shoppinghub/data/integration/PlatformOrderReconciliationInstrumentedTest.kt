package com.example.shoppinghub.data.integration

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.tracking.CapturedParcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PlatformOrderReconciliationInstrumentedTest {
    @Test
    fun ownershipSurvivesReloadAndDeletedPlatformOrdersStayRemoved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storage = File(context.cacheDir, "reconciliation-${UUID.randomUUID()}.json")
        try {
            val original = LocalOrderRepository(storageFile = storage, asyncPreload = false)
            original.importCsv(csv("TB202612010001", "TB202612010002"), fromWebSync = true, syncAccountKey = "fixture-account-a")
            original.importCsv(csv("TB202612010003"))

            val reloaded = LocalOrderRepository(storageFile = storage, asyncPreload = false)
            val removed = reloaded.reconcilePlatformSnapshot(
                ShoppingPlatform.TAOBAO,
                setOf("TB202612010002"),
                completeEvidence("fixture-account-a"),
            )
            assertEquals(1, removed)

            val persisted = LocalOrderRepository(storageFile = storage, asyncPreload = false)
            assertNull(persisted.findOrderById("ORDER-TAOBAO-TB202612010001"))
            assertNotNull(persisted.findOrderById("ORDER-TAOBAO-TB202612010002"))
            assertNotNull("普通CSV订单不能随平台对账删除", persisted.findOrderById("ORDER-TAOBAO-TB202612010003"))
            persisted.upsertCapturedParcel(CapturedParcel(
                platform = ShoppingPlatform.TAOBAO,
                title = "旧通知包裹",
                carrier = "中通快递",
                trackingNo = "78123456789001",
                pickupCode = "12-3-4567",
                pickupStation = "测试菜鸟驿站",
                status = OrderStatus.PENDING_PICKUP,
                eventDescription = "包裹已到菜鸟驿站，请凭码取件",
                dedupeKey = "deleted-parcel-notification",
            ))
            assertEquals("删除墓碑重载后仍应阻止旧通知重新插入订单", 2, persisted.snapshotOrders().size)
            assertEquals(
                "另一个账号的空列表不能删除原账号订单",
                0,
                persisted.reconcilePlatformSnapshot(ShoppingPlatform.TAOBAO, emptySet(), completeEvidence("fixture-account-b")),
            )
        } finally {
            storage.delete()
            File(storage.parentFile, "${storage.name}.tmp").delete()
        }
    }

    @Test
    fun partialSnapshotAndFailedAuthenticationKeepPersistedOrders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storage = File(context.cacheDir, "partial-reconciliation-${UUID.randomUUID()}.json")
        try {
            val repository = LocalOrderRepository(storageFile = storage, asyncPreload = false)
            repository.importCsv(csv("TB202612010001"), fromWebSync = true, syncAccountKey = "fixture-account-a")
            listOf(
                completeEvidence("fixture-account-a").copy(truncated = true),
                completeEvidence("fixture-account-a").copy(authenticated = false),
                completeEvidence("fixture-account-a").copy(allOrdersScope = false),
                completeEvidence("fixture-account-a").copy(reachedEnd = false),
                completeEvidence("fixture-account-a").copy(parseFailed = true),
            ).forEach { evidence ->
                assertEquals(0, repository.reconcilePlatformSnapshot(ShoppingPlatform.TAOBAO, emptySet(), evidence))
            }
            val reloaded = LocalOrderRepository(storageFile = storage, asyncPreload = false)
            assertEquals(1, reloaded.snapshotOrders().size)
        } finally {
            storage.delete()
            File(storage.parentFile, "${storage.name}.tmp").delete()
        }
    }

    private fun completeEvidence(account: String) = PlatformSnapshotEvidence(
        accountKey = account,
        authenticated = true,
        allOrdersScope = true,
        reachedEnd = true,
    )

    private fun csv(vararg numbers: String): String = buildString {
        appendLine("platform,orderId,title,amount,status,createdAt,carrier,trackingNo")
        numbers.forEach { number ->
            appendLine("淘宝,$number,测试蓝牙耳机,199.00,运输中,2026-12-01T01:00:00Z,中通快递,78123456789${number.takeLast(3)}")
        }
    }
}
