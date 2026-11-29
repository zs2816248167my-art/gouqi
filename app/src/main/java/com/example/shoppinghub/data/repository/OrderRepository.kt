package com.example.shoppinghub.data.repository

import com.example.shoppinghub.data.model.Order
import kotlinx.coroutines.flow.Flow

interface OrderRepository {
    fun observeOrders(): Flow<List<Order>>
    suspend fun refresh()
}
