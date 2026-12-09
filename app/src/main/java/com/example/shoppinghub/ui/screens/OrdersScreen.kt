package com.example.shoppinghub.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderSortOption
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.components.AnimatedCountText
import com.example.shoppinghub.ui.components.AnimatedCurrencyText
import com.example.shoppinghub.ui.components.EmptyOrders
import com.example.shoppinghub.ui.components.LinearCard
import com.example.shoppinghub.ui.components.LinearPullToRefreshBox
import com.example.shoppinghub.ui.components.OrderCard
import com.example.shoppinghub.ui.components.PlatformFilterRow
import com.example.shoppinghub.ui.components.StatusFilterRow
import com.example.shoppinghub.ui.components.linearPressScale
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.LinearTokens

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
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val columns = if (screenWidthDp >= 700) 2 else 1
    val hasActiveFilter = searchQuery.isNotBlank() || selectedPlatform != null || selectedStatus != null
    val searchInteractionSource = remember { MutableInteractionSource() }
    val isSearchFocused by searchInteractionSource.collectIsFocusedAsState()
    val searchScale by animateFloatAsState(
        targetValue = if (isSearchFocused) 1.008f else 1f,
        animationSpec = LinearTokens.SpringBouncy,
        label = "searchFocusScale",
    )

    LinearPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            top = 14.dp,
            end = 16.dp,
            bottom = 14.dp + bottomOverlayPadding,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "command_bar", span = { GridItemSpan(maxLineSpan) }) {
            LinearCard(shape = RoundedCornerShape(LinearTokens.CardRadius)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // iOS Spotlight 风格全圆角胶囊搜索栏（聚焦带微光扩张感）
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            interactionSource = searchInteractionSource,
                            placeholder = {
                                Text(
                                    "搜索商品、订单号、运单号、取件码或规格",
                                    color = colors.mutedInk,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.Search,
                                    contentDescription = "搜索",
                                    tint = colors.mutedInk,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { onSearchQueryChange("") }) {
                                        Icon(
                                            Icons.Filled.Clear,
                                            contentDescription = "清空搜索",
                                            tint = colors.mutedInk,
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = colors.ink,
                                unfocusedTextColor = colors.ink,
                                focusedContainerColor = colors.surfaceSubtle,
                                unfocusedContainerColor = colors.surfaceSubtle,
                                focusedBorderColor = colors.accentBright.copy(alpha = 0.72f),
                                unfocusedBorderColor = Color.Transparent,
                                cursorColor = colors.accentBright,
                            ),
                            shape = CircleShape,
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer {
                                    scaleX = searchScale
                                    scaleY = searchScale
                                },
                        )
                        Box {
                            val sortSource = remember { MutableInteractionSource() }
                            Row(
                                modifier = Modifier
                                    .linearPressScale(interactionSource = sortSource, pressedScale = 0.94f)
                                    .clip(CircleShape)
                                    .background(colors.surfaceElevated)
                                    .border(1.dp, colors.border, CircleShape)
                                    .clickable(
                                        interactionSource = sortSource,
                                        indication = null,
                                    ) {
                                        LinearHaptics.tick(view)
                                        sortMenuExpanded = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.SwapVert,
                                    contentDescription = "排序",
                                    tint = colors.accentBright,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(sortOption.label, color = colors.ink, fontSize = 12.sp, maxLines = 1)
                            }
                            DropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                                containerColor = colors.surfaceElevated,
                            ) {
                                OrderSortOption.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                option.label,
                                                color = if (option == sortOption) colors.accentBright else colors.ink,
                                                fontWeight = if (option == sortOption) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        },
                                        onClick = {
                                            LinearHaptics.tick(view)
                                            onSortChanged(option)
                                            sortMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    PlatformFilterRow(selectedPlatform, onPlatformSelected)
                    StatusFilterRow(selectedStatus, onStatusSelected)

                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("共 ", color = colors.mutedInk, fontSize = 13.sp)
                        AnimatedCountText(
                            count = filteredOrders.size,
                            suffix = " 笔",
                            color = colors.ink,
                            style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                        )
                        Text(" · 合计 ", color = colors.mutedInk, fontSize = 13.sp)
                        AnimatedCurrencyText(
                            amountFen = filteredAmountFen,
                            prefix = "¥",
                            color = colors.accentBright,
                            style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp),
                            modifier = Modifier.weight(1f),
                        )
                        AnimatedVisibility(
                            visible = hasActiveFilter,
                            enter = scaleIn(initialScale = 0.85f) + fadeIn(),
                            exit = scaleOut(targetScale = 0.85f) + fadeOut(),
                        ) {
                            TextButton(onClick = {
                                LinearHaptics.tick(view)
                                onResetFilters()
                            }) {
                                Text("重置筛选", color = colors.accentBright, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        if (filteredOrders.isEmpty()) {
            item(key = "orders_empty", span = { GridItemSpan(maxLineSpan) }) {
                EmptyOrders(
                    onImport = onImport,
                    onImportScreenshot = onImportScreenshot,
                    title = if (totalOrderCount == 0) "暂无订单" else "没有匹配的订单",
                    subtitle = if (totalOrderCount == 0) "点击下方截图导入、CSV导入或去控制中心同步订单" else "尝试清空搜索关键词或调整筛选条件",
                )
            }
        } else {
            items(filteredOrders, key = { it.id }) { order ->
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
    }
    }
}
