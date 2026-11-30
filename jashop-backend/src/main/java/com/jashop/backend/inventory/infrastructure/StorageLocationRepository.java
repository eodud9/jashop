package com.jashop.backend.inventory.infrastructure;

import java.util.Optional;
import com.jashop.backend.inventory.domain.StorageLocation;
import com.jashop.backend.inventory.domain.StorageLocationType;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface StorageLocationRepository extends JpaRepository<StorageLocation, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from StorageLocation l where l.id = :id")
    Optional<StorageLocation> findByIdForUpdate(@Param("id") Long id);

    // 엔티티를 미리 로딩하지 않고 불변 소속 ID만 읽어 잠금 순서를 결정한다.
    interface Owner { Long getId(); Long getStoreId(); }
    @Query("select l.id as id, l.storeId as storeId from StorageLocation l where l.id = :id")
    Optional<Owner> findOwner(@Param("id") Long id);

    @Query("""
            select l from StorageLocation l
            where (:includeInactive = true or l.active = true)
              and (:type is null or l.type = :type)
              and (:storeId is null or l.storeId = :storeId)
            """)
    Page<StorageLocation> findPage(@Param("type") StorageLocationType type, @Param("storeId") Long storeId,
            @Param("includeInactive") boolean includeInactive, Pageable page);
}
