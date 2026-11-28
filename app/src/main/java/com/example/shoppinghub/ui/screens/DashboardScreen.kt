package com.example.shoppinghub.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.DashboardMetrics
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.components.BentoKpiGrid
import com.example.shoppinghub.ui.components.EmptyOrders
import com.example.shoppinghub.ui.components.FulfillmentAndQuickControlPanel
import com.example.shoppinghub.ui.components.OrderCard
import com.example.shoppinghub.ui.components.PlatformDonutChartPanel
import com.example.shoppinghub.ui.components.PriorityPickupBoard
import com.example.shoppinghub.ui.components.SpendingHeroBanner
import com.example.shoppinghub.ui.components.StatusFilterRow
import com.example.shoppinghub.ui.theme.AppColors

private const val DASHBOARD_PREVIEW_LIMIT = 12

@Composable
fun DashboardScreen(
    metrics: DashboardMetrics,
    filteredOrders: List<Order>,
    selectedPlatform: ShoppingPlatform?,
    selectedStatus: OrderStatus?,
    connectedPlatforms: Set<ShoppingPlatform> = emptySet(),
    platformNeedsRelogin: Set<ShoppingPlatform> = emptySet(),
    activeSyncPlatforms: Set<ShoppingPlatform> = emptySet(),
    backgroundSyncEnabled: Boolean = true,
    onPlatformSelected: (ShoppingPlatform?) -> Unit,
    onStatusSelected: (OrderStatus?) -> Unit,
    onImport: () -> Unit,
    onCaptureClipboard: () -> Unit,
    onRefreshAllTracking: () -> Unit,
    onSyncAllNow: () -> Unit = {},
    onConnectPlatform: (ShoppingPlatform) -> Unit = {},
    onOpenSyncSettings: () -> Unit = {},
    onNavigateToOrders: () -> Unit = {},
    onMarkPickedUp: (Order) -> Unit,
    onCopied: (String) -> Unit,
    onOrderClick: (Order) -> Unit,
    modifier: Modifier = Modifier,
) {
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isExpanded = screenWidthDp >= 840
    val isMedium = screenWidthDp >= 600
    val previewOrders = remember(filteredOrders) { filteredOrders.take(DASHBOARD_PREVIEW_LIMIT) }
    val previewRows = remember(previewOrders) { previewOrders.chunked(2) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (isExpanded) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SpendingHeroBanner(
                        metrics = metrics,
                        connectedCount = connectedPlatforms.size,
                        activeSyncPlatforms = activeSyncPlatforms,
                        backgroundSyncEnabled = backgroundSyncEnabled,
                        onResetFilters = {
                            onPlatformSelected(null)
                            onStatusSelected(null)
                        },
                        modifier = Modifier.weight(1.1f).fillMaxHeight(),
                    )
                    BentoKpiGrid(
                        metrics = metrics,
                        selectedStatus = selectedStatus,
                        columns = 2,
                        onStatusToggle = { target ->
                            onStatusSelected(if (selectedStatus == target) null else target)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            item {
                SpendingHeroBanner(
                    metrics = metrics,
                    connectedCount = connectedPlatforms.size,
                    activeSyncPlatforms = activeSyncPlatforms,
                    backgroundSyncEnabled = backgroundSyncEnabled,
                    onResetFilters = {
                        onPlatformSelected(null)
                        onStatusSelected(null)
                    },
                )
            }
            item {
                BentoKpiGrid(
                    metrics = metrics,
                    selectedStatus = selectedStatus,
                    columns = if (isMedium) 4 else 2,
                    onStatusToggle = { target ->
                        onStatusSelected(if (selectedStatus == target) null else target)
                    },
                )
            }
        }

        if (metrics.pendingPickupOrders.isNotEmpty()) {
            item {
                PriorityPickupBoard(
                    orders = metrics.pendingPickupOrders,
                    totalPickupCount = metrics.pendingPickupCount,
                    onMarkPickedUp = onMarkPickedUp,
                    onCopied = onCopied,
                    onOrderClick = onOrderClick,
                )
            }
        }

        if (isMedium) {
            item {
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
                        metrics = metrics,
                        connectedPlatforms = connectedPlatforms,
                        platformNeedsRelogin = platformNeedsRelogin,
                        activeSyncPlatforms = activeSyncPlatforms,
                        backgroundSyncEnabled = backgroundSyncEnabled,
                        onCaptureClipboard = onCaptureClipboard,
                        onRefreshAllTracking = onRefreshAllTracking,
                        onSyncAllNow = onSyncAllNow,
                        onImport = onImport,
                        onConnectPlatform = onConnectPlatform,
                        onOpenSyncSettings = onOpenSyncSettings,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        } else {
            item {
                PlatformDonutChartPanel(
                    metrics = metrics,
                    selectedPlatform = selectedPlatform,
                    onPlatformSelected = onPlatformSelected,
                )
            }
            item {
                FulfillmentAndQuickControlPanel(
                    metrics = metrics,
                    connectedPlatforms = connectedPlatforms,
                    platformNeedsRelogin = platformNeedsRelogin,
                    activeSyncPlatforms = activeSyncPlatforms,
                    backgroundSyncEnabled = backgroundSyncEnabled,
                    onCaptureClipboard = onCaptureClipboard,
                    onRefreshAllTracking = onRefreshAllTracking,
                    onSyncAllNow = onSyncAllNow,
                    onImport = onImport,
                    onConnectPlatform = onConnectPlatform,
                    onOpenSyncSettings = onOpenSyncSettings,
                )
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val filterDesc = listOfNotNull(selectedPlatform?.label, selectedStatus?.label).joinToString(" · ")
                Text(
                    if (filterDesc.isBlank()) "最近订单" else "最近订单 · $filterDesc",
                    color = AppColors.Ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onNavigateToOrders) {
                    Text("查看全部 (${filteredOrders.size}) ›", fontSize = 12.sp)
                }
            }
        }

        item { StatusFilterRow(selectedStatus, onStatusSelected) }

        if (previewOrders.isEmpty()) {
            item { EmptyOrders(onImport) }
        } else if (isMedium) {
            items(previewRows, key = { row -> row.joinToString("_") { it.id } }) { rowOrders ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                OrderCard(order = order, onClick = onOrderClick, onCopied = onCopied)
            }
        }

        if (filteredOrders.size > DASHBOARD_PREVIEW_LIMIT) {
            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    OutlinedButton(onClick = onNavigateToOrders) {
                        Text("查看全部 ${filteredOrders.size} 笔订单")
                    }
                }
            }
        }
    }
}
