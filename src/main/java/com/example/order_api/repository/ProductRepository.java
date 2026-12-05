package com.example.order_api.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.example.order_api.entity.Product;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {

}
