package com.example.order_api.dto;

import java.time.LocalDateTime;

import com.example.order_api.entity.Order;

public record OrderResponse(Long orderId, Long productId, Integer quantity, Long totalAmount, LocalDateTime createdAt) {
    public static OrderResponse from(Order order) {
        // 合計金額を計算
        Long totalAmount = order.getUnitPrice() * order.getQuantity();

        return new OrderResponse(order.getId(), order.getProductId(), order.getQuantity(), totalAmount,
                order.getCreatedAt());
    }
}
