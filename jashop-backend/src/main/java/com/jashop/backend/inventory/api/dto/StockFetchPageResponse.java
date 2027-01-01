package com.jashop.backend.inventory.api.dto;
import java.util.List;
import org.springframework.data.domain.Page;
import com.jashop.backend.inventory.domain.StockFetchRequest;
public record StockFetchPageResponse(List<StockFetchResponse> content,int page,int size,long totalElements,int totalPages) {
    public static StockFetchPageResponse from(Page<StockFetchRequest> page) {
        return new StockFetchPageResponse(page.getContent().stream().map(StockFetchResponse::from).toList(),page.getNumber(),page.getSize(),page.getTotalElements(),page.getTotalPages());
    }
}
