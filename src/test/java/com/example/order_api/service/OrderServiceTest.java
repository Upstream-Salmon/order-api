package com.example.order_api.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.order_api.dto.OrderRequest;
import com.example.order_api.dto.OrderResponse;
import com.example.order_api.entity.Order;
import com.example.order_api.entity.Product;
import com.example.order_api.repository.OrderRepository;
import com.example.order_api.repository.ProductRepository;

@ExtendWith(MockitoExtension.class)
public class OrderServiceTest {
    @Mock
    ProductRepository productRepository;
    @Mock
    OrderRepository orderRepository;
    OrderService orderService;

    @BeforeEach
    void setUp() {
        Instant instant = Instant.parse("2026-12-03T01:13:00Z");
        ZoneId zone = ZoneId.of("Asia/Tokyo");
        Clock clock = Clock.fixed(instant, zone);

        orderService = new OrderService(orderRepository, productRepository, clock);
    }

    @Test
    void 在庫が足りれば注文が作られ在庫が減る() {
        Product product = new Product("mouse", 5000L, 10L);
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(productRepository.decreaseStock(1L, 2)).thenReturn(1);
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        OrderResponse response = orderService.create(new OrderRequest(1L, 2));

        assertThat(response.totalAmount()).isEqualTo(10000L);
        assertThat(response.createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 3, 10, 13));
        verify(orderRepository).save(any(Order.class));
        verify(productRepository).decreaseStock(1L, 2);
    }

    @Test
    void 在庫がなければ409() {
        Product product = new Product("mouse", 5000L, 10L);
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(productRepository.decreaseStock(1L, 11)).thenReturn(0);

        assertThatThrownBy(() -> orderService.create(new OrderRequest(1L, 11)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void 在庫ピッタリ() {
        Product product = new Product("mouse", 5000L, 10L);
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        when(productRepository.decreaseStock(1L, 10)).thenReturn(1);
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> invocation.getArgument(0));

        OrderResponse response = orderService.create(new OrderRequest(1L, 10));

        assertThat(response.totalAmount()).isEqualTo(50000L);
        verify(orderRepository).save(any(Order.class));
    }

    @Test
    void 商品が存在しなければ404() {
        when(productRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.create(new OrderRequest(999L, 1))).isInstanceOfSatisfying(
                ResponseStatusException.class, e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void 注文があれば取得する() {
        Order order = new Order(1L, 1L, 2, 5000L, LocalDateTime.of(2026, 12, 3, 10, 13));
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        OrderResponse response = orderService.get(1L);

        assertThat(response.productId()).isEqualTo(1L);
        assertThat(response.quantity()).isEqualTo(2);
        assertThat(response.totalAmount()).isEqualTo(10000L);
        assertThat(response.createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 3, 10, 13));
    }

    @Test
    void 注文がなければ404() {
        when(orderRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.get(999L)).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
