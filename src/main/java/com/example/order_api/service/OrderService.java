package com.example.order_api.service;

import java.time.Clock;
import java.time.LocalDateTime;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.order_api.dto.OrderRequest;
import com.example.order_api.dto.OrderResponse;
import com.example.order_api.entity.Order;
import com.example.order_api.entity.Product;
import com.example.order_api.repository.OrderRepository;
import com.example.order_api.repository.ProductRepository;

@Service
public class OrderService {
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final Clock clock;
    private static final Long FIXED_USER_ID = 1L;

    public OrderService(OrderRepository orderRepository, ProductRepository productRepository, Clock clock) {
        this.productRepository = productRepository;
        this.orderRepository = orderRepository;
        this.clock = clock;
    }

    @Transactional
    public OrderResponse create(OrderRequest request) {
        // 商品が存在しなければ404
        Product product = productRepository.findById(request.productId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "商品が見つかりませんでした。"));

        // 在庫がなければ409
        int updateCount = productRepository.decreaseStock(request.productId(), request.quantity());
        if (updateCount == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "指定された商品の在庫がありません。");
        }

        Order order = new Order(request.productId(), FIXED_USER_ID, request.quantity(), product.getPrice(),
                LocalDateTime.now(clock));

        order = orderRepository.save(order);

        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public OrderResponse get(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "注文が見つかりませんでした。"));

        return OrderResponse.from(order);
    }
}
