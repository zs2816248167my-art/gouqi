package com.example.shoppinghub.ui.screens

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.DashboardMetrics
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.components.BentoKpiGrid
import com.example.shoppinghub.ui.components.DashboardPlatformBar
import com.example.shoppinghub.ui.components.DashboardTimeRangeBar
import com.example.shoppinghub.ui.components.EmptyOrders
import com.example.shoppinghub.ui.components.FulfillmentAndQuickControlPanel
import com.example.shoppinghub.ui.components.LinearCard
import com.example.shoppinghub.ui.components.LinearGhostButton
import com.example.shoppinghub.ui.components.LinearPullToRefreshBox
import com.example.shoppinghub.ui.components.OrderCard
import com.example.shoppinghub.ui.components.PlatformDonutChartPanel
import com.example.shoppinghub.ui.components.PriorityPickupBoard
import com.example.shoppinghub.ui.components.SpendingHeroBanner
import com.example.shoppinghub.ui.components.StaggeredReveal
import com.example.shoppinghub.ui.components.StatusFilterRow
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.TabularNumberStyle

private const val DASHBOARD_PREVIEW_LIMIT = 12

@Composable
fun DashboardScreen(
    metrics: DashboardMetrics,
    viewMetrics: DashboardMetrics = metrics,
    platformOrderCounts: Map<ShoppingPlatform, Int> = emptyMap(),
    filteredOrders: List<Order>,
    selectedPlatform: ShoppingPlatform?,
    selectedStatus: OrderStatus?,
    connectedPlatforms: Set<ShoppingPlatform> = emptySet(),
    platformNeedsRelogin: Set<ShoppingPlatform> = emptySet(),
    activeSyncPlatforms: Set<ShoppingPlatform> = emptySet(),
    backgroundSyncEnabled: Boolean = true,
    orderMaxAgeDays: Int = PlatformSessionStore.DEFAULT_ORDER_MAX_AGE_DAYS,
    userPhone: String = "",
    isRefreshing: Boolean = false,
    bottomOverlayPadding: Dp = 16.dp,
    onPlatformSelected: (ShoppingPlatform?) -> Unit,
    onStatusSelected: (OrderStatus?) -> Unit,
    onSelectOrderMaxAgeDays: (Int) -> Unit = {},
    onRefresh: () -> Unit = {},
    onImport: () -> Unit,
    onImportScreenshot: () -> Unit = {},
    onCaptureClipboard: () -> Unit,
    onRefreshAllTracking: () -> Unit,
    onSyncAllNow: () -> Unit = {},
    onConnectPlatform: (ShoppingPlatform) -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    onOpenPhoneLookup: () -> Unit = {},
    onOpenPickupCodeLookup: () -> Unit = {},
    onNavigateToOrders: () -> Unit = {},
    onMarkPickedUp: (Order) -> Unit,
    onCopied: (String) -> Unit,
    onOrderClick: (Order) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isExpanded = screenWidthDp >= 840
    val isMedium = screenWidthDp >= 600
    val previewOrders = remember(filteredOrders) { filteredOrders.take(DASHBOARD_PREVIEW_LIMIT) }
    val previewRows = remember(previewOrders) { previewOrders.chunked(2) }
    val listState = rememberLazyListState()
    val parallaxMaxPx = with(LocalDensity.current) { 180.dp.toPx() }
    val heroScrollProgress by remember(parallaxMaxPx) {
        derivedStateOf {
            if (listState.firstVisibleItemIndex == 0) {
                (listState.firstVisibleItemScrollOffset / parallaxMaxPx).coerceIn(0f, 1f)
            } else {
                1f
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.chromeBg)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DashboardTimeRangeBar(
                selectedDays = orderMaxAgeDays,
                onSelectDays = onSelectOrderMaxAgeDays,
            )
            DashboardPlatformBar(
                selectedPlatform = selectedPlatform,
                platformOrderCounts = platformOrderCounts,
                onSelectPlatform = onPlatformSelected,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )

        LinearPullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 12.dp,
                end = 16.dp,
                bottom = 14.dp + bottomOverlayPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
        if (isExpanded) {
            item(key = "hero_kpi_row") {
                StaggeredReveal(index = 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SpendingHeroBanner(
                            metrics = viewMetrics,
                            connectedCount = connectedPlatforms.size,
                            activeSyncPlatforms = activeSyncPlatforms,
                            backgroundSyncEnabled = backgroundSyncEnabled,
                            orderMaxAgeDays = orderMaxAgeDays,
                            selectedPlatform = selectedPlatform,
                            onResetFilters = {
                                onPlatformSelected(null)
                                onStatusSelected(null)
                            },
                            modifier = Modifier
                                .weight(1.1f)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    val p = heroScrollProgress
                                    scaleX = 1f - 0.02f * p
                                    scaleY = 1f - 0.02f * p
                                    alpha = 1f - 0.10f * p
                                },
                        )
                        BentoKpiGrid(
                            metrics = viewMetrics,
                            selectedStatus = selectedStatus,
                            columns = 2,
                            onStatusToggle = { target ->
                                onStatusSelected(if (selectedStatus == target) null else target)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        } else {
            item(key = "hero_banner") {
                StaggeredReveal(index = 0) {
                    SpendingHeroBanner(
                        metrics = viewMetrics,
                        connectedCount = connectedPlatforms.size,
                        activeSyncPlatforms = activeSyncPlatforms,
                        backgroundSyncEnabled = backgroundSyncEnabled,
                        orderMaxAgeDays = orderMaxAgeDays,
                        selectedPlatform = selectedPlatform,
                        onResetFilters = {
                            onPlatformSelected(null)
                            onStatusSelected(null)
                        },
                        modifier = Modifier.graphicsLayer {
                            val p = heroScrollProgress
                            scaleX = 1f - 0.025f * p
                            scaleY = 1f - 0.025f * p
                            translationY = -6.dp.toPx() * p
                            alpha = 1f - 0.14f * p
                        },
                    )
                }
            }
            item(key = "bento_kpi") {
                StaggeredReveal(index = 1) {
                    BentoKpiGrid(
                        metrics = viewMetrics,
                        selectedStatus = selectedStatus,
                        columns = if (isMedium) 4 else 2,
                        onStatusToggle = { target ->
                            onStatusSelected(if (selectedStatus == target) null else target)
                        },
                    )
                }
            }
        }

        if (viewMetrics.pendingPickupOrders.isNotEmpty()) {
            item(key = "pickup_board") {
                StaggeredReveal(index = 2) {
                    PriorityPickupBoard(
                        orders = viewMetrics.pendingPickupOrders,
                        totalPickupCount = viewMetrics.pendingPickupCount,
                        onMarkPickedUp = onMarkPickedUp,
                        onCopied = onCopied,
                        onOrderClick = onOrderClick,
                    )
                }
            }
        }

        if (isMedium) {
            item(key = "charts_and_controls") {
                StaggeredReveal(index = 3) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        PlatformDonutChartPanel(
                            metrics = metrics,
                            selectedPlatform = selectedPlatform,
                            onPlatformSelected = onPlatformSelected,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                        FulfillmentAndQuickControlPanel(
                            metrics = viewMetrics,
                            connectedPlatforms = connectedPlatforms,
                            platformNeedsRelogin = platformNeedsRelogin,
                            activeSyncPlatforms = activeSyncPlatforms,
                            backgroundSyncEnabled = backgroundSyncEnabled,
                            userPhone = userPhone,
                            onCaptureClipboard = onCaptureClipboard,
                            onRefreshAllTracking = onRefreshAllTracking,
                            onSyncAllNow = onSyncAllNow,
                            onImport = onImport,
                            onImportScreenshot = onImportScreenshot,
                            onConnectPlatform = onConnectPlatform,
                            onOpenSyncSettings = onOpenSyncSettings,
                            onOpenPhoneLookup = onOpenPhoneLookup,
                            onOpenPickupCodeLookup = onOpenPickupCodeLookup,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        } else {
            item(key = "donut_chart") {
                StaggeredReveal(index = 3) {
                    PlatformDonutChartPanel(
                        metrics = metrics,
                        selectedPlatform = selectedPlatform,
                        onPlatformSelected = onPlatformSelected,
                    )
                }
            }
            item(key = "fulfillment_controls") {
                StaggeredReveal(index = 4) {
                    FulfillmentAndQuickControlPanel(
                        metrics = viewMetrics,
                        connectedPlatforms = connectedPlatforms,
                        platformNeedsRelogin = platformNeedsRelogin,
                        activeSyncPlatforms = activeSyncPlatforms,
                        backgroundSyncEnabled = backgroundSyncEnabled,
                        userPhone = userPhone,
                        onCaptureClipboard = onCaptureClipboard,
                        onRefreshAllTracking = onRefreshAllTracking,
                        onSyncAllNow = onSyncAllNow,
                        onImport = onImport,
                        onImportScreenshot = onImportScreenshot,
                        onConnectPlatform = onConnectPlatform,
                        onOpenSyncSettings = onOpenSyncSettings,
                        onOpenPhoneLookup = onOpenPhoneLookup,
                        onOpenPickupCodeLookup = onOpenPickupCodeLookup,
                    )
                }
            }
        }

        item(key = "recent_header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val filterDesc = listOfNotNull(selectedPlatform?.label, selectedStatus?.label).joinToString(" · ")
                Text(
                    text = if (filterDesc.isBlank()) "最近订单" else "最近订单 · $filterDesc",
                    color = colors.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    letterSpacing = (-0.2).sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onNavigateToOrders) {
                    Text(
                        "查看全部 (${filteredOrders.size}) ›",
                        color = colors.accentBright,
                        fontSize = 12.sp,
                        style = TabularNumberStyle,
                    )
                }
            }
        }

        item(key = "status_filter") {
            StatusFilterRow(selectedStatus, onStatusSelected)
        }

        if (previewOrders.isEmpty()) {
            if (selectedPlatform != null || selectedStatus != null) {
                item(key = "empty_filtered_orders") {
                    LinearCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val scopeLabel = listOfNotNull(selectedPlatform?.label, selectedStatus?.label).joinToString(" · ")
                            Text(
                                text = "$scopeLabel 暂无符合条件的订单",
                                color = colors.ink,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            Text(
                                text = "可切换其他购物平台，或恢复查看全部订单。",
                                color = colors.mutedInk,
                                fontSize = 12.sp,
                            )
                            LinearGhostButton(
                                onClick = {
                                    onPlatformSelected(null)
                                    onStatusSelected(null)
                                },
                            ) {
                                Text("查看全部订单", color = colors.accentBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else {
                item(key = "empty_orders") { EmptyOrders(onImport) }
            }
        } else if (isMedium) {
            items(previewRows, key = { row -> row.joinToString("_") { it.id } }) { rowOrders ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = tween(220),
                            placementSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
                            fadeOutSpec = tween(160),
                        ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowOrders.forEach { order ->
                        OrderCard(
                            order = order,
                            onClick = onOrderClick,
                            onCopied = onCopied,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowOrders.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            items(previewOrders, key = { it.id }) { order ->
                OrderCard(
                    order = order,
                    onClick = onOrderClick,
                    onCopied = onCopied,
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(220),
                        placementSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
                        fadeOutSpec = tween(160),
                    ),
                )
            }
        }

        if (filteredOrders.size > DASHBOARD_PREVIEW_LIMIT) {
            item(key = "view_all_btn") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    LinearGhostButton(onClick = onNavigateToOrders) {
                        Text(
                            "查看全部 ${filteredOrders.size} 笔订单",
                            color = colors.ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }
        }
        }
        }
    }
}
