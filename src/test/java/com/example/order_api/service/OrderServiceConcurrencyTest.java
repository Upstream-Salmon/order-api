package com.example.order_api.service;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.example.order_api.TestcontainersConfiguration;
import com.example.order_api.dto.OrderRequest;
import com.example.order_api.dto.OrderResponse;
import com.example.order_api.entity.Product;
import com.example.order_api.repository.OrderRepository;
import com.example.order_api.repository.ProductRepository;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
public class OrderServiceConcurrencyTest {
    @Autowired
    OrderService orderService;
    @Autowired
    ProductRepository productRepository;
    @Autowired
    OrderRepository orderRepository;

    Long productId;

    @BeforeEach
    void setUp() {
        productId = productRepository.save(new Product("concurrency-test", 1000L, 10L)).getId();
    }

    @AfterEach
    void tearDown() {
        orderRepository.deleteAll();
        productRepository.deleteById(productId);
    }

    @Test
    void 在庫10に20件同時注文しても売り越されない() throws Exception {
        int n = 20;

        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<OrderResponse>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            futures.add(pool.submit(() -> {
                start.await(); // 号令がかかるまで全員ここで待つ
                return orderService.create(new OrderRequest(productId, 1));
            }));
        }
        start.countDown(); // 一斉スタート

        int success = 0;
        int conflict = 0;
        for (Future<OrderResponse> f : futures) {
            try {
                f.get();
                success++;
            } catch (ExecutionException e) {
                if (e.getCause() instanceof ResponseStatusException rse
                        && rse.getStatusCode() == HttpStatus.CONFLICT) {
                    conflict++;
                } else {
                    throw e;
                }
            }
        }
        pool.shutdown();

        Long stock = productRepository.findById(productId).orElseThrow().getStock();
        int s = success;
        int c = conflict;
        assertAll(() -> assertEquals(0L, stock, "在庫"),
                () -> assertEquals(10, s, "成功件数"),
                () -> assertEquals(10, c, "409の件数"),
                () -> assertEquals(10L, orderRepository.countByProductId(productId), "注文件数"),
                () -> assertEquals(10L, stock + s, "初期在庫 = 最終在庫 + 成功件数"));
    }
}
