package com.pos.backend.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pos.backend.dto.ProductRequest;
import com.pos.backend.model.AppUser;
import com.pos.backend.model.Category;
import com.pos.backend.model.UserRole;
import com.pos.backend.repository.CategoryRepository;
import com.pos.backend.repository.ProductRepository;
import com.pos.backend.security.JwtService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProductSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private ProductRepository productRepository;

    @Test
    @DisplayName("GET /products without JWT token returns 401 Unauthorized")
    void shouldDenyUnauthenticatedAccess() throws Exception {
        mockMvc.perform(get("/products"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("POST /products with CASHIER role returns 403 Forbidden")
    void shouldDenyProductCreationForCashier() throws Exception {
        AppUser cashier = AppUser.builder()
                .id(99L)
                .username("cashier_user")
                .role(UserRole.CASHIER)
                .build();
        String cashierToken = jwtService.issue(cashier);

        ProductRequest req = new ProductRequest(
                "SKU-TEST-01",
                "885999900001",
                "Test Item",
                BigDecimal.valueOf(25.0),
                BigDecimal.valueOf(15.0),
                1L,
                null,
                10,
                5,
                true,
                null
        );

        mockMvc.perform(post("/products")
                        .header("Authorization", "Bearer " + cashierToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("POST /products/bulk with CASHIER role returns 403 Forbidden")
    void shouldDenyBulkProductCreationForCashier() throws Exception {
        AppUser cashier = AppUser.builder()
                .id(99L)
                .username("cashier_user")
                .role(UserRole.CASHIER)
                .build();
        String cashierToken = jwtService.issue(cashier);

        com.pos.backend.dto.ProductDtos.BulkImportRequest bulkReq =
                new com.pos.backend.dto.ProductDtos.BulkImportRequest(
                        1L,
                        List.of(new com.pos.backend.dto.ProductDtos.BulkProductRow(
                                "SKU-BULK-01",
                                "885000000099",
                                "Bulk Product",
                                "General",
                                BigDecimal.valueOf(50.0),
                                BigDecimal.valueOf(30.0),
                                10,
                                2
                        ))
                );

        mockMvc.perform(post("/products/bulk")
                        .header("Authorization", "Bearer " + cashierToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(bulkReq)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("POST /products accepts compressed base64 photo data URLs longer than 500 chars")
    void shouldAcceptLargeCompressedPhotoDataUrl() throws Exception {
        Category cat = categoryRepository.save(Category.builder()
                .name("หมวดรูปทดสอบ-" + System.nanoTime())
                .icon("photo_camera")
                .sortOrder(99)
                .active(true)
                .build());

        AppUser manager = AppUser.builder()
                .id(100L)
                .username("manager_photo_tester")
                .role(UserRole.MANAGER)
                .build();
        String managerToken = jwtService.issue(manager);

        String longDataUrl = "data:image/jpeg;base64," + "A".repeat(4000);
        String uniqueCode = String.valueOf(System.nanoTime()).substring(0, 8);
        ProductRequest req = new ProductRequest(
                "SKU-PHOTO-" + uniqueCode,
                "885777" + uniqueCode,
                "สินค้าถ่ายจากมือถือ",
                BigDecimal.valueOf(45.0),
                BigDecimal.valueOf(30.0),
                cat.getId(),
                longDataUrl,
                0,
                2,
                true,
                null
        );

        try {
            mockMvc.perform(post("/products")
                            .header("Authorization", "Bearer " + managerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isCreated());
        } finally {
            productRepository.findByBarcode("885777" + uniqueCode).ifPresent(productRepository::delete);
            categoryRepository.deleteById(cat.getId());
        }
    }

    @Test
    @DisplayName("GET /products/page returns paginated products with search and category filter")
    void shouldReturnPaginatedProducts() throws Exception {
        Category cat = categoryRepository.save(Category.builder()
                .name("หมวดแบ่งหน้า-" + System.nanoTime())
                .icon("apps")
                .sortOrder(98)
                .active(true)
                .build());

        AppUser manager = AppUser.builder()
                .id(101L)
                .username("manager_page_tester")
                .role(UserRole.MANAGER)
                .build();
        String token = jwtService.issue(manager);
        String prefix = "PG" + String.valueOf(System.nanoTime()).substring(0, 6);

        List<String> createdBarcodes = new java.util.ArrayList<>();
        try {
            for (int i = 1; i <= 5; i++) {
                String bc = "88591" + prefix.substring(2) + i;
                createdBarcodes.add(bc);
                ProductRequest req = new ProductRequest(
                        prefix + "-" + i,
                        bc,
                        "สินค้าแบ่งหน้า " + prefix + " #" + i,
                        BigDecimal.valueOf(10 * i),
                        BigDecimal.valueOf(5 * i),
                        cat.getId(),
                        null,
                        0,
                        2,
                        true,
                        null
                );
                mockMvc.perform(post("/products")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                        .andExpect(status().isCreated());
            }

            // Page 0, size 2 filtered by categoryId -> 2 items, totalElements=5, totalPages=3
            mockMvc.perform(get("/products/page")
                            .param("page", "0")
                            .param("size", "2")
                            .param("categoryId", String.valueOf(cat.getId()))
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(2))
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.first").value(true))
                    .andExpect(jsonPath("$.last").value(false));

            // Page 2 (last page), size 2 -> 1 remaining item
            mockMvc.perform(get("/products/page")
                            .param("page", "2")
                            .param("size", "2")
                            .param("q", prefix)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(1))
                    .andExpect(jsonPath("$.last").value(true));
        } finally {
            for (String bc : createdBarcodes) {
                productRepository.findByBarcode(bc).ifPresent(productRepository::delete);
            }
            categoryRepository.deleteById(cat.getId());
        }
    }
}
