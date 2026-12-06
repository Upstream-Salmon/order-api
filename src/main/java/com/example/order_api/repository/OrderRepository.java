package com.example.order_api.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.example.order_api.entity.Order;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    long countByProductId(Long productId);
}
