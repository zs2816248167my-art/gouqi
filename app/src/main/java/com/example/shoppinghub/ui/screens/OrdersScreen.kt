package com.example.shoppinghub.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.ui.components.*
import com.example.shoppinghub.ui.theme.*

@Composable
fun OrdersScreen(
    filteredOrders: List<Order>,
    filteredAmountFen: Long,
    totalOrderCount: Int,
    searchQuery: String,
    selectedPlatform: ShoppingPlatform?,
    selectedStatus: OrderStatus?,
    sortOption: OrderSortOption,
    isRefreshing: Boolean = false,
    orderAlertMap: Map<String, OrderAlert> = emptyMap(),
    bottomOverlayPadding: Dp = 16.dp,
    onSearchQueryChange: (String) -> Unit,
    onPlatformSelected: (ShoppingPlatform?) -> Unit,
    onStatusSelected: (OrderStatus?) -> Unit,
    onSortChanged: (OrderSortOption) -> Unit,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit = {},
    onImport: () -> Unit,
    onImportScreenshot: (() -> Unit)? = null,
    onCopied: (String) -> Unit,
    onOrderClick: (Order) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val columns = if (LocalConfiguration.current.screenWidthDp >= 700) 2 else 1
    val hasActiveFilter = searchQuery.isNotBlank() || selectedPlatform != null || selectedStatus != null
    val searchSource = remember { MutableInteractionSource() }
    val isSearchFocused by searchSource.collectIsFocusedAsState()
    val searchScale by animateFloatAsState(if (isSearchFocused) 1.008f else 1f, LinearTokens.SpringBouncy, label = "searchFocusScale")

    LinearPullToRefreshBox(isRefreshing = isRefreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 14.dp + bottomOverlayPadding),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "command_bar", span = { GridItemSpan(maxLineSpan) }) {
                LinearCard(shape = RoundedCornerShape(LinearTokens.CardRadius)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = onSearchQueryChange,
                                interactionSource = searchSource,
                                placeholder = { Text("搜索商品、订单号、运单号、取件码或规格", color = colors.mutedInk, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "搜索", tint = colors.mutedInk, modifier = Modifier.size(18.dp)) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(onClick = { onSearchQueryChange("") }) {
                                            Icon(Icons.Filled.Clear, contentDescription = "清空搜索", tint = colors.mutedInk, modifier = Modifier.size(17.dp))
                                        }
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = colors.ink, unfocusedTextColor = colors.ink,
                                    focusedContainerColor = colors.surfaceSubtle, unfocusedContainerColor = colors.surfaceSubtle,
                                    focusedBorderColor = colors.accentBright.copy(alpha = 0.72f), unfocusedBorderColor = Color.Transparent,
                                    cursorColor = colors.accentBright,
                                ),
                                shape = CircleShape,
                                singleLine = true,
                                modifier = Modifier.weight(1f).graphicsLayer { scaleX = searchScale; scaleY = searchScale },
                            )
                            Box {
                                val sortSource = remember { MutableInteractionSource() }
                                Row(
                                    modifier = Modifier
                                        .linearPressScale(sortSource, 0.94f)
                                        .clip(CircleShape)
                                        .background(colors.surfaceElevated)
                                        .border(1.dp, colors.border, CircleShape)
                                        .clickable(sortSource, null) { LinearHaptics.tick(view); sortMenuExpanded = true }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.SwapVert, contentDescription = "排序", tint = colors.accentBright, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(sortOption.label, color = colors.ink, fontSize = 12.sp, maxLines = 1)
                                }
                                DropdownMenu(sortMenuExpanded, { sortMenuExpanded = false }, containerColor = colors.surfaceElevated) {
                                    OrderSortOption.entries.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(option.label, color = if (option == sortOption) colors.accentBright else colors.ink, fontWeight = if (option == sortOption) FontWeight.SemiBold else FontWeight.Normal) },
                                            onClick = { LinearHaptics.tick(view); onSortChanged(option); sortMenuExpanded = false },
                                        )
                                    }
                                }
                            }
                        }
                        PlatformFilterRow(selectedPlatform, onPlatformSelected)
                        StatusFilterRow(selectedStatus, onStatusSelected)
                        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("共 ", color = colors.mutedInk, fontSize = 13.sp)
                            AnimatedCountText(filteredOrders.size, suffix = " 笔", color = colors.ink, style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
                            Text(" · 合计 ", color = colors.mutedInk, fontSize = 13.sp)
                            AnimatedCurrencyText(filteredAmountFen, prefix = "¥", color = colors.accentBright, style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp), modifier = Modifier.weight(1f))
                            AnimatedVisibility(hasActiveFilter, enter = scaleIn(initialScale = 0.85f) + fadeIn(), exit = scaleOut(targetScale = 0.85f) + fadeOut()) {
                                TextButton(onClick = { LinearHaptics.tick(view); onResetFilters() }) { Text("重置筛选", color = colors.accentBright, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
            if (filteredOrders.isEmpty()) {
                item(key = "orders_empty", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyOrders(
                        onImport = onImport, onImportScreenshot = onImportScreenshot,
                        title = if (totalOrderCount == 0) "暂无订单" else "没有匹配的订单",
                        subtitle = if (totalOrderCount == 0) "点击下方截图导入、CSV导入或去控制中心同步订单" else "尝试清空搜索关键词或调整筛选条件",
                    )
                }
            } else {
                items(filteredOrders, key = { it.id }) { order ->
                    OrderCard(order, onOrderClick, onCopied, Modifier.animateItem(tween(220), spring(0.78f, 380f), tween(160)), alert = orderAlertMap[order.id])
                }
            }
        }
    }
}
