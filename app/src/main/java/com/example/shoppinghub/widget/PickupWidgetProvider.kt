package com.example.shoppinghub.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.example.shoppinghub.EXTRA_OPEN_ORDER_ID
import com.example.shoppinghub.MainActivity
import com.example.shoppinghub.R
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderAlertType
import com.example.shoppinghub.data.model.OrderAnalytics
import com.example.shoppinghub.data.model.detectOrderAlerts
import com.example.shoppinghub.data.repository.LocalOrderRepository
import java.time.Instant

data class PickupWidgetItem(val orderId: String, val pickupCode: String, val station: String, val title: String, val platformLabel: String)
data class PickupWidgetSnapshot(
    val pendingCount: Int,
    val overdueCount: Int,
    val items: List<PickupWidgetItem>,
    val pageIndex: Int = 0,
    val totalPages: Int = 1,
)

/**
 * 将本页 0..4 件待取包裹映射到 4 个 Bento 槽位（[上左, 上右, 下左, 下右]）：
 * - 1 件：[0, null, null, null]（单卡全屏铺满）
 * - 2 件：[0, null, 1, null]（上下两张宽卡铺满）
 * - 3 件：[0, null, 1, 2]（上 1 宽卡 + 下 2 方格 Bento 铺满）
 * - 4 件：[0, 1, 2, 3]（标准 2×2 四宫格铺满）
 */
fun mapItemsToBentoSlots(items: List<PickupWidgetItem>): List<PickupWidgetItem?> = when (items.size) {
    0 -> listOf(null, null, null, null)
    1 -> listOf(items[0], null, null, null)
    2 -> listOf(items[0], null, items[1], null)
    3 -> listOf(items[0], null, items[1], items[2])
    else -> listOf(items[0], items[1], items[2], items[3])
}

fun buildPickupWidgetSnapshot(
    orders: List<Order>,
    now: Instant = Instant.now(),
    maxItems: Int = 4,
    pageIndex: Int = 0,
): PickupWidgetSnapshot {
    val realOrders = orders.filterNot(Order::isDemo)
    val pending = OrderAnalytics.computeDashboardMetrics(realOrders, now).pendingPickupOrders.filterNot(Order::isDemo)
    val sorted = pending.sortedWith(compareByDescending<Order> { !it.shipment?.pickupCode.isNullOrBlank() }.thenByDescending { it.createdAt })
    val pageSize = maxItems.coerceAtLeast(1)
    val totalPages = if (sorted.isEmpty()) 1 else (sorted.size + pageSize - 1) / pageSize
    val safePage = pageIndex.coerceIn(0, totalPages - 1)
    val items = sorted.drop(safePage * pageSize).take(pageSize)
        .map { order -> PickupWidgetItem(order.id, order.shipment?.pickupCode.orEmpty(), order.shipment?.pickupStation.orEmpty(), order.title, order.platform.label) }
    val overdue = detectOrderAlerts(realOrders, now).count { it.type == OrderAlertType.PICKUP_OVERDUE }
    return PickupWidgetSnapshot(pending.size, overdue, items, safePage, totalPages)
}

class PickupWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        updateWidgets(context, manager, appWidgetIds, pageDeltaById = emptyMap())
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        appWidgetIds.forEach { prefs.remove(pageKey(it)) }
        prefs.apply()
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH_WIDGET -> {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, PickupWidgetProvider::class.java))
                if (ids.isNotEmpty()) updateWidgets(context, manager, ids, emptyMap())
            }
            ACTION_PREV_PAGE, ACTION_NEXT_PAGE -> {
                val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    val delta = if (intent.action == ACTION_NEXT_PAGE) 1 else -1
                    val manager = AppWidgetManager.getInstance(context)
                    updateWidgets(context, manager, intArrayOf(widgetId), mapOf(widgetId to delta))
                }
            }
            else -> super.onReceive(context, intent)
        }
    }

    private fun updateWidgets(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray, pageDeltaById: Map<Int, Int>) {
        val pending = goAsync()
        val appContext = context.applicationContext
        Thread {
            try {
                val repository = LocalOrderRepository.getInstance(appContext)
                repository.ensureLoaded()
                val orders = repository.snapshotOrders()
                val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                appWidgetIds.forEach { widgetId ->
                    val currentPage = prefs.getInt(pageKey(widgetId), 0) + (pageDeltaById[widgetId] ?: 0)
                    val snapshot = buildPickupWidgetSnapshot(orders, maxItems = PAGE_SIZE, pageIndex = currentPage)
                    if (snapshot.pageIndex != prefs.getInt(pageKey(widgetId), 0)) {
                        prefs.edit().putInt(pageKey(widgetId), snapshot.pageIndex).apply()
                    }
                    manager.updateAppWidget(widgetId, createViews(appContext, widgetId, snapshot))
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "com.example.shoppinghub.action.REFRESH_PICKUP_WIDGET"
        const val ACTION_PREV_PAGE = "com.example.shoppinghub.action.PICKUP_WIDGET_PREV_PAGE"
        const val ACTION_NEXT_PAGE = "com.example.shoppinghub.action.PICKUP_WIDGET_NEXT_PAGE"
        private const val PREFS_NAME = "pickup_widget_prefs"
        private const val PAGE_SIZE = 4
        private fun pageKey(widgetId: Int) = "page_$widgetId"

        fun requestUpdate(context: Context) {
            runCatching {
                context.applicationContext.sendBroadcast(Intent(context, PickupWidgetProvider::class.java).setAction(ACTION_REFRESH_WIDGET))
            }
        }

        private fun createViews(context: Context, widgetId: Int, snapshot: PickupWidgetSnapshot): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_pickup_board)
            views.setTextViewText(R.id.widget_count, "${snapshot.pendingCount}")
            views.setTextViewText(R.id.widget_overdue, if (snapshot.overdueCount > 0) "${snapshot.overdueCount} 件超期" else "")
            views.setViewVisibility(R.id.widget_overdue, if (snapshot.overdueCount > 0) View.VISIBLE else View.GONE)
            val isEmpty = snapshot.pendingCount == 0
            views.setViewVisibility(R.id.widget_empty_view, if (isEmpty) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_grid, if (isEmpty) View.GONE else View.VISIBLE)

            val slots = mapItemsToBentoSlots(snapshot.items)
            val showRow2 = slots[2] != null || slots[3] != null
            views.setViewVisibility(R.id.widget_row_2, if (showRow2) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_spacer_v, if (showRow2) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_spacer_row1, if (slots[1] != null) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_spacer_row2, if (slots[3] != null) View.VISIBLE else View.GONE)

            val cellIds = intArrayOf(R.id.widget_item_1, R.id.widget_item_2, R.id.widget_item_3, R.id.widget_item_4)
            val codeIds = intArrayOf(R.id.widget_code_1, R.id.widget_code_2, R.id.widget_code_3, R.id.widget_code_4)
            val stationIds = intArrayOf(R.id.widget_station_1, R.id.widget_station_2, R.id.widget_station_3, R.id.widget_station_4)
            val titleIds = intArrayOf(R.id.widget_title_1, R.id.widget_title_2, R.id.widget_title_3, R.id.widget_title_4)

            for (index in cellIds.indices) {
                val item = slots[index]
                val cell = cellIds[index]
                views.setViewVisibility(cell, if (item == null) View.GONE else View.VISIBLE)
                if (item != null) {
                    val isFullWidth = (index == 0 && slots[1] == null) || (index == 2 && slots[3] == null)
                    val codeSizeSp = when {
                        snapshot.items.size == 1 -> 28f
                        isFullWidth -> 23f
                        else -> 20f
                    }
                    views.setTextViewTextSize(codeIds[index], TypedValue.COMPLEX_UNIT_SP, codeSizeSp)
                    views.setTextViewText(codeIds[index], item.pickupCode.ifBlank { "待取件" })
                    views.setTextViewText(stationIds[index], item.station.ifBlank { item.platformLabel })
                    views.setTextViewText(titleIds[index], item.title)
                    val open = Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_ORDER_ID, item.orderId)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    val pi = PendingIntent.getActivity(context, widgetId * 10 + index + 100, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    views.setOnClickPendingIntent(cell, pi)
                }
            }

            // 翻页栏：总页数 > 1 时显示
            val showPager = snapshot.totalPages > 1
            views.setViewVisibility(R.id.widget_pager_bar, if (showPager) View.VISIBLE else View.GONE)
            if (showPager) {
                views.setTextViewText(R.id.widget_page_indicator, "${snapshot.pageIndex + 1} / ${snapshot.totalPages}")
                views.setTextColor(R.id.widget_prev_page, if (snapshot.pageIndex > 0) Color.parseColor("#DCE6F2") else Color.parseColor("#55DCE6F2"))
                views.setTextColor(R.id.widget_next_page, if (snapshot.pageIndex < snapshot.totalPages - 1) Color.parseColor("#DCE6F2") else Color.parseColor("#55DCE6F2"))
                val prevIntent = Intent(context, PickupWidgetProvider::class.java).setAction(ACTION_PREV_PAGE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                val nextIntent = Intent(context, PickupWidgetProvider::class.java).setAction(ACTION_NEXT_PAGE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                views.setOnClickPendingIntent(R.id.widget_prev_page, PendingIntent.getBroadcast(context, widgetId * 10 + 2, prevIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                views.setOnClickPendingIntent(R.id.widget_next_page, PendingIntent.getBroadcast(context, widgetId * 10 + 3, nextIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            }

            val openApp = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_title_area, openApp)
            val refresh = PendingIntent.getBroadcast(context, 1, Intent(context, PickupWidgetProvider::class.java).setAction(ACTION_REFRESH_WIDGET), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widget_refresh, refresh)
            return views
        }
    }
}
