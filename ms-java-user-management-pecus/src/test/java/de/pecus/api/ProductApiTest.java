package de.pecus.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import de.pecus.api.controllers.impl.ProductControllerImpl;
import de.pecus.api.entities.ProductDO;
import de.pecus.api.error.ApiExceptionHandler;
import de.pecus.api.repositories.usuarios.BrandRepository;
import de.pecus.api.repositories.usuarios.CategoryRepository;
import de.pecus.api.repositories.usuarios.ProductRepository;
import de.pecus.api.repositories.usuarios.SubCategoryRepository;
import de.pecus.api.services.usuarios.impl.ProductServiceImpl;

/** Paging, searching, long names and duplicate races of /product, without a database. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProductApiTest {

    @Mock ProductRepository productRepository;
    @Mock BrandRepository brandRepository;
    @Mock CategoryRepository categoryRepository;
    @Mock SubCategoryRepository subCategoryRepository;
    @InjectMocks ProductServiceImpl service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ProductControllerImpl controller = new ProductControllerImpl();
        ReflectionTestUtils.setField(controller, "productService", service);
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ApiExceptionHandler()).build();
        when(productRepository.findList(any(), any(), any())).thenReturn(new PageImpl<>(Collections.emptyList()));
    }

    private Pageable listed(String query) throws Exception {
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        mvc.perform(get("/product/list" + query)).andExpect(status().isOk());
        verify(productRepository).findList(any(), any(), pageable.capture());
        return pageable.getValue();
    }

    @Test
    void pagingDefaultsToTheFirstTenById() throws Exception {
        Pageable pageable = listed("?orderBy&orderType");
        assertEquals(0, pageable.getPageNumber());
        assertEquals(10, pageable.getPageSize());
        assertEquals("id: ASC", pageable.getSort().toString());
    }

    @Test
    void pageSizeIsCapped() throws Exception {
        assertEquals(500, listed("?page=1&size=100000&orderBy=name&orderType=desc").getPageSize());
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=0", "page=-1", "size=0", "size=-5", "size=abc", "orderBy=brand.name",
            "orderBy=nope", "orderType=sideways", "page=2147483647&size=500"})
    void invalidPagingIsABadRequest(String query) throws Exception {
        mvc.perform(get("/product/list?" + query)).andExpect(status().isBadRequest());
    }

    @Test
    void searchTermsAreFoldedLikeTheStoredNames() throws Exception {
        mvc.perform(get("/product/list").param("name", " café müsli ")).andExpect(status().isOk());
        verify(productRepository).findList(eq("CAFE MUSLI"), any(), any());
    }

    private static String product(String name) {
        return "{\"name\":\"" + name + "\",\"descripcion\":\"d\"}";
    }

    @Test
    void namesAreTruncatedAfterUpperCasing() throws Exception {
        when(productRepository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        ArgumentCaptor<ProductDO> saved = ArgumentCaptor.forClass(ProductDO.class);
        mvc.perform(post("/product").contentType(MediaType.APPLICATION_JSON).content(product("ß".repeat(100))))
                .andExpect(status().isCreated());
        verify(productRepository).saveAndFlush(saved.capture());
        assertEquals("S".repeat(100), saved.getValue().getName());
    }

    @Test
    void losingTheUniqueIndexRaceIsADuplicateError() throws Exception {
        when(productRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("x",
                new SQLException("duplicate key", "23505")));
        mvc.perform(post("/product").contentType(MediaType.APPLICATION_JSON).content(product("Twix")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].key", is("DUPLICATED_ERROR")));
    }
}
