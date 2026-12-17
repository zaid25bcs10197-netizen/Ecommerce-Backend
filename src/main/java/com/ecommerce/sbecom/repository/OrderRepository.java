package com.ecommerce.sbecom.repository;

import com.ecommerce.sbecom.model.Order;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

@Repository

public interface OrderRepository extends CrudRepository<Order, Long> {
}
