package com.example.shoppinghub.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderSortOption
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.ui.components.EmptyOrders
import com.example.shoppinghub.ui.components.OrderCard
import com.example.shoppinghub.ui.components.PlatformFilterRow
import com.example.shoppinghub.ui.components.StatusFilterRow
import com.example.shoppinghub.ui.theme.AppColors
import com.example.shoppinghub.ui.theme.TabularNumberStyle

@Composable
fun OrdersScreen(
    filteredOrders: List<Order>,
    filteredAmountFen: Long,
    totalOrderCount: Int,
    searchQuery: String,
    selectedPlatform: ShoppingPlatform?,
    selectedStatus: OrderStatus?,
    sortOption: OrderSortOption,
    onSearchQueryChange: (String) -> Unit,
    onPlatformSelected: (ShoppingPlatform?) -> Unit,
    onStatusSelected: (OrderStatus?) -> Unit,
    onSortChanged: (OrderSortOption) -> Unit,
    onResetFilters: () -> Unit,
    onImport: () -> Unit,
    onCopied: (String) -> Unit,
    onOrderClick: (Order) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val columns = if (screenWidthDp >= 700) 2 else 1
    val hasActiveFilter = searchQuery.isNotBlank() || selectedPlatform != null || selectedStatus != null

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Surface(
                color = AppColors.CardWhite,
                border = BorderStroke(1.dp, AppColors.CardBorder),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = {
                                Text(
                                    "搜索商品、订单号、运单号、取件码或规格",
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "搜索") },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { onSearchQueryChange("") }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "清空搜索")
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Box {
                            OutlinedButton(onClick = { sortMenuExpanded = true }) {
                                Text(sortOption.label, fontSize = 12.sp, maxLines = 1)
                            }
                            DropdownMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                                OrderSortOption.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        onClick = {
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

                    HorizontalDivider(color = AppColors.DividerLight)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "共 ${filteredOrders.size} 笔",
                            color = AppColors.Ink,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            style = TabularNumberStyle,
                        )
                        Text(
                            " · 合计 ¥${filteredAmountFen.toYuan()}",
                            color = AppColors.Blue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            style = TabularNumberStyle,
                            modifier = Modifier.weight(1f),
                        )
                        if (hasActiveFilter) {
                            TextButton(onClick = onResetFilters) {
                                Text("重置筛选", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        if (filteredOrders.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyOrders(
                    onImport = onImport,
                    title = if (totalOrderCount == 0) "暂无订单" else "没有匹配的订单",
                    subtitle = if (totalOrderCount == 0) "点击下方导入或去设置页同步平台订单" else "尝试清空搜索关键词或调整筛选条件",
                )
            }
        } else {
            items(filteredOrders, key = { it.id }) { order ->
                OrderCard(order = order, onClick = onOrderClick, onCopied = onCopied)
            }
        }
    }
}