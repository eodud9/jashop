package com.jashop.backend.inventory.infrastructure;
import java.util.*;
import com.jashop.backend.inventory.domain.*;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
public interface StockFetchRequestRepository extends JpaRepository<StockFetchRequest,Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from StockFetchRequest r where r.id=:id")
    Optional<StockFetchRequest> findByIdForUpdate(@Param("id") Long id);
    @Query(value="""
            SELECT id FROM stock_fetch_requests WHERE assigned_to=:userId AND released_at IS NULL
            AND (status IN ('ACCEPTED','IN_TRANSIT') OR (status='UNAVAILABLE' AND outbound_at IS NOT NULL AND returned_at IS NULL))
            FOR UPDATE
            """,nativeQuery=true)
    List<Long> findUnfinishedForUpdate(@Param("userId") Long userId);
    interface Assignment {
        Long getAssignedTo();
        Long getDestinationStoreId();
    }

    @Query("select r.assignedTo as assignedTo, r.destinationStoreId as destinationStoreId from StockFetchRequest r where r.id = :id")
    Optional<Assignment> findAssignment(@Param("id") Long id);

    @Query(value = """
            SELECT id FROM stock_fetch_requests WHERE assigned_to = :userId AND returned_at IS NULL
            AND ((released_at IS NULL AND ((status = 'ACCEPTED' AND outbound_at IS NOT NULL) OR status = 'IN_TRANSIT'
                OR (status = 'UNAVAILABLE' AND outbound_at IS NOT NULL)))
                OR (released_at IS NOT NULL AND COALESCE(outbound_at, departed_at) IS NOT NULL))
            FOR UPDATE
            """, nativeQuery = true)
    List<Long> findAwayForUpdate(@Param("userId") Long userId);

    Page<StockFetchRequest> findByDestinationStoreId(Long destinationStoreId, Pageable page);
    Page<StockFetchRequest> findByRequestedBy(Long requestedBy, Pageable page);
}
