package com.jashop.backend.inventory.infrastructure;
import com.jashop.backend.inventory.domain.StockVerification;
import org.springframework.data.jpa.repository.JpaRepository;
public interface StockVerificationRepository extends JpaRepository<StockVerification,Long> {}
