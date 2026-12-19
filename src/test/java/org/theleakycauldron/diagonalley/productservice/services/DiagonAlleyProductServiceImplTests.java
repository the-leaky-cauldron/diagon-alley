package org.theleakycauldron.diagonalley.productservice.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.theleakycauldron.diagonalley.outboxservice.entities.Outbox;
import org.theleakycauldron.diagonalley.outboxservice.repositories.DiagonAlleyRDBOutboxRepository;
import org.theleakycauldron.diagonalley.outboxservice.services.DiagonAlleyOutboxEventPublisher;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyCreateCategoryRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyCreateCategoryResponseDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyCreateProductRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyCreateProductResponseDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyDeleteProductRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyDeleteProductResponseDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyGetProductsResponseDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyUpdateProductRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyUpdateProductResponseDTO;
import org.theleakycauldron.diagonalley.productservice.entities.Manufacturer;
import org.theleakycauldron.diagonalley.productservice.entities.Price;
import org.theleakycauldron.diagonalley.inventoryservice.services.DiagonAlleyStockService;
import org.theleakycauldron.diagonalley.productservice.entities.ProductCategory;
import org.theleakycauldron.diagonalley.productservice.entities.ProductJpaEntity;
import org.theleakycauldron.diagonalley.productservice.entities.documents.ProductDocument;
import org.theleakycauldron.diagonalley.productservice.exceptions.CategoryAlreadyExistsException;
import org.theleakycauldron.diagonalley.productservice.exceptions.CategoryNotFoundException;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductAlreadyDeletedException;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductAlreadyExistsException;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductIdentifierMissingException;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductNotFoundException;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyElasticProductRepository;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBCategoryRepository;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBManufacturerRepository;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBPriceRepository;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBProductRepository;

import com.fasterxml.uuid.Generators;

class DiagonAlleyProductServiceImplTests {

    private DiagonAlleyRDBProductRepository productRepository;
    private DiagonAlleyRDBCategoryRepository categoryRepository;
    private DiagonAlleyRDBOutboxRepository outboxRepository;
    private DiagonAlleyOutboxEventPublisher outboxEventPublisher;
    private DiagonAlleyElasticProductRepository elasticRepository;
    private DiagonAlleyRDBManufacturerRepository manufacturerRepository;
    private DiagonAlleyRDBPriceRepository priceRepository;
    private DiagonAlleyStockService stockService;
    private DiagonAlleyProductServiceImpl service;

    @BeforeEach
    void setUp() {
        productRepository = mock(DiagonAlleyRDBProductRepository.class);
        categoryRepository = mock(DiagonAlleyRDBCategoryRepository.class);
        outboxRepository = mock(DiagonAlleyRDBOutboxRepository.class);
        outboxEventPublisher = mock(DiagonAlleyOutboxEventPublisher.class);
        elasticRepository = mock(DiagonAlleyElasticProductRepository.class);
        manufacturerRepository = mock(DiagonAlleyRDBManufacturerRepository.class);
        priceRepository = mock(DiagonAlleyRDBPriceRepository.class);
        stockService = mock(DiagonAlleyStockService.class);
        service = new DiagonAlleyProductServiceImpl(
                productRepository,
                categoryRepository,
                Generators.timeBasedReorderedGenerator(),
                outboxRepository,
                outboxEventPublisher,
                manufacturerRepository,
                priceRepository,
                elasticRepository,
                stockService);
    }

    // ---- addProduct ----

    @Test
    void addProduct_savesProductAndOutboxRow() {
        ProductCategory wands = ProductCategory.builder().name("Wands").build();
        when(productRepository.findByName("Elder Wand")).thenReturn(Optional.empty());
        when(categoryRepository.findByName("Wands")).thenReturn(Optional.of(wands));
        when(productRepository.save(any(ProductJpaEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(outboxRepository.save(any(Outbox.class))).thenAnswer(invocation -> invocation.getArgument(0));

        DiagonAlleyCreateProductResponseDTO response = service.addProduct(productRequest(new ArrayList<>(List.of("wand", "rare"))));

        ArgumentCaptor<ProductJpaEntity> saved = ArgumentCaptor.forClass(ProductJpaEntity.class);
        verify(productRepository).save(saved.capture());
        ProductJpaEntity product = saved.getValue();
        assertEquals("Elder Wand", product.getName());
        assertEquals("Unbeatable", product.getDescription());
        assertEquals("https://example.com/wand.png", product.getImageURL());
        assertSame(wands, product.getProductCategory());
        assertEquals("Ollivanders", product.getManufacturer().getName());
        assertEquals(5000.0, product.getPrice().getAmount());
        assertEquals(10.0, product.getPrice().getDiscount());
        assertEquals(4.5, product.getRating());
        assertTrue(product.getTags().containsAll(List.of("wand", "rare")));
        assertTrue(product.getTags().contains(product.getUuid().toString()), "the product uuid is stored as a tag");

        ArgumentCaptor<Outbox> outbox = ArgumentCaptor.forClass(Outbox.class);
        verify(outboxRepository).save(outbox.capture());
        assertSame(product, outbox.getValue().getProductJpaEntity());
        assertEquals(product.getUuid(), outbox.getValue().getUuid());

        assertEquals(product.getUuid().toString(), response.getUuid());
        assertEquals("Product: Elder Wand has been created", response.getResponse());
    }

    @Test
    void addProduct_createsTheStockRowOfTheProduct() {
        arrangeSuccessfulAdd();

        service.addProduct(productRequest(new ArrayList<>(), 7));

        ArgumentCaptor<ProductJpaEntity> saved = ArgumentCaptor.forClass(ProductJpaEntity.class);
        verify(productRepository).save(saved.capture());
        verify(stockService).createStock(saved.getValue().getUuid(), 7);
    }

    @Test
    void addProduct_withoutStock_createsARowOfZero() {
        arrangeSuccessfulAdd();

        service.addProduct(productRequest(new ArrayList<>(), null));

        verify(stockService).createStock(any(), org.mockito.ArgumentMatchers.eq(0L));
    }

    @Test
    void addProduct_throwsWhenNameAlreadyExists() {
        when(productRepository.findByName("Elder Wand")).thenReturn(Optional.of(ProductJpaEntity.builder().build()));

        assertThrows(ProductAlreadyExistsException.class, () -> service.addProduct(productRequest(new ArrayList<>())));

        verify(productRepository, never()).save(any());
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void addProduct_throwsWhenCategoryDoesNotExist() {
        when(productRepository.findByName("Elder Wand")).thenReturn(Optional.empty());
        when(categoryRepository.findByName("Wands")).thenReturn(Optional.empty());

        assertThrows(CategoryNotFoundException.class, () -> service.addProduct(productRequest(new ArrayList<>())));

        verify(productRepository, never()).save(any());
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void addProduct_acceptsRequestWithoutTags() {
        when(productRepository.findByName("Elder Wand")).thenReturn(Optional.empty());
        when(categoryRepository.findByName("Wands")).thenReturn(Optional.of(ProductCategory.builder().name("Wands").build()));
        when(productRepository.save(any(ProductJpaEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(outboxRepository.save(any(Outbox.class))).thenAnswer(invocation -> invocation.getArgument(0));

        DiagonAlleyCreateProductResponseDTO response = service.addProduct(productRequest(null));

        assertNotNull(response.getUuid());
        verify(productRepository).save(any(ProductJpaEntity.class));
    }

    @Test
    void addProduct_reusesAnExistingManufacturerWithTheSameName() {
        Manufacturer existing = Manufacturer.builder().name("Ollivanders").build();
        when(productRepository.findByName("Elder Wand")).thenReturn(Optional.empty());
        when(categoryRepository.findByName("Wands")).thenReturn(Optional.of(ProductCategory.builder().name("Wands").build()));
        when(manufacturerRepository.findFirstByNameOrderByIdAsc("Ollivanders")).thenReturn(Optional.of(existing));
        when(productRepository.save(any(ProductJpaEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(outboxRepository.save(any(Outbox.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.addProduct(productRequest(new ArrayList<>()));

        ArgumentCaptor<ProductJpaEntity> saved = ArgumentCaptor.forClass(ProductJpaEntity.class);
        verify(productRepository).save(saved.capture());
        assertSame(existing, saved.getValue().getManufacturer());
    }

    // ---- addCategory ----

    @Test
    void addCategory_savesNewCategory() {
        when(categoryRepository.findByName("Wands")).thenReturn(Optional.empty());

        DiagonAlleyCreateCategoryResponseDTO response = service.addCategory(new DiagonAlleyCreateCategoryRequestDTO("Wands"));

        ArgumentCaptor<ProductCategory> saved = ArgumentCaptor.forClass(ProductCategory.class);
        verify(categoryRepository).save(saved.capture());
        assertEquals("Wands", saved.getValue().getName());
        assertNotNull(saved.getValue().getUuid());
        assertFalse(saved.getValue().isDeleted());
        assertEquals("Wands", response.getResponse());
    }

    @Test
    void addCategory_throwsWhenCategoryAlreadyExists() {
        when(categoryRepository.findByName("Wands")).thenReturn(Optional.of(ProductCategory.builder().name("Wands").build()));

        assertThrows(CategoryAlreadyExistsException.class,
                () -> service.addCategory(new DiagonAlleyCreateCategoryRequestDTO("Wands")));

        verify(categoryRepository, never()).save(any());
    }

    // ---- updateProduct ----

    @Test
    void updateProduct_findsProductByUuid() {
        ProductJpaEntity product = existingProduct();
        when(productRepository.findByUuid(product.getUuid())).thenReturn(Optional.of(product));
        when(productRepository.save(product)).thenReturn(product);

        DiagonAlleyUpdateProductResponseDTO response = service.updateProduct(
                DiagonAlleyUpdateProductRequestDTO.builder().uuid(product.getUuid()).description("New text").build());

        assertEquals("New text", product.getDescription());
        assertEquals(product.getUuid().toString(), response.getUuid());
        verify(productRepository).save(product);
    }

    @Test
    void updateProduct_findsProductByNameWhenNoUuidGiven() {
        ProductJpaEntity product = existingProduct();
        when(productRepository.findByName("Elder Wand")).thenReturn(Optional.of(product));
        when(productRepository.save(product)).thenReturn(product);

        service.updateProduct(DiagonAlleyUpdateProductRequestDTO.builder().name("Elder Wand").description("New text").build());

        assertEquals("New text", product.getDescription());
        verify(productRepository).save(product);
    }

    @Test
    void updateProduct_changesOnlySuppliedFields() {
        ProductJpaEntity product = existingProduct();
        Price originalPrice = product.getPrice();
        Manufacturer originalManufacturer = product.getManufacturer();
        when(productRepository.findByUuid(product.getUuid())).thenReturn(Optional.of(product));
        when(productRepository.save(product)).thenReturn(product);

        service.updateProduct(DiagonAlleyUpdateProductRequestDTO.builder()
                .uuid(product.getUuid())
                .description("New text")
                .build());

        assertEquals("New text", product.getDescription());
        assertEquals("Elder Wand", product.getName());
        assertEquals("https://example.com/old.png", product.getImageURL());
        assertEquals(4.5, product.getRating());
        assertEquals(List.of("wand"), product.getTags());
        assertSame(originalPrice, product.getPrice());
        assertSame(originalManufacturer, product.getManufacturer());
    }

    @Test
    void updateProduct_replacesThePriceAndDeletesTheOldOne() {
        ProductJpaEntity product = existingProduct();
        Price oldPrice = product.getPrice();
        when(productRepository.findByUuid(product.getUuid())).thenReturn(Optional.of(product));
        when(productRepository.save(product)).thenReturn(product);

        service.updateProduct(DiagonAlleyUpdateProductRequestDTO.builder()
                .uuid(product.getUuid()).price(150.0).discount(5.0).build());

        assertEquals(150.0, product.getPrice().getAmount());
        assertEquals(5.0, product.getPrice().getDiscount());
        verify(priceRepository).delete(oldPrice);
    }

    @Test
    void updateProduct_manufacturer_isLookedUpByNameAndNeverDeleted() {
        ProductJpaEntity product = existingProduct();
        Manufacturer shared = Manufacturer.builder().name("Gringotts").build();
        when(productRepository.findByUuid(product.getUuid())).thenReturn(Optional.of(product));
        when(productRepository.save(product)).thenReturn(product);
        when(manufacturerRepository.findFirstByNameOrderByIdAsc("Gringotts")).thenReturn(Optional.of(shared));

        service.updateProduct(DiagonAlleyUpdateProductRequestDTO.builder()
                .uuid(product.getUuid()).manufacturer("Gringotts").build());

        assertSame(shared, product.getManufacturer());
        verify(manufacturerRepository, never()).delete(any());
        verify(manufacturerRepository, never()).deleteByName(any());
    }

    @Test
    void updateProduct_manufacturer_isCreatedWhenNoneHasThatName() {
        ProductJpaEntity product = existingProduct();
        Manufacturer old = product.getManufacturer();
        when(productRepository.findByUuid(product.getUuid())).thenReturn(Optional.of(product));
        when(productRepository.save(product)).thenReturn(product);
        when(manufacturerRepository.findFirstByNameOrderByIdAsc("Gringotts")).thenReturn(Optional.empty());

        service.updateProduct(DiagonAlleyUpdateProductRequestDTO.builder()
                .uuid(product.getUuid()).manufacturer("Gringotts").build());

        assertEquals("Gringotts", product.getManufacturer().getName());
        assertFalse(product.getManufacturer() == old);
        verify(manufacturerRepository, never()).delete(any());
    }

    @Test
    void updateProduct_throwsWhenNeitherUuidNorNameGiven() {
        assertThrows(ProductIdentifierMissingException.class,
                () -> service.updateProduct(DiagonAlleyUpdateProductRequestDTO.builder().description("New text").build()));

        verify(productRepository, never()).save(any());
    }

    @Test
    void updateProduct_throwsWhenProductNotFound() {
        UUID uuid = UUID.randomUUID();
        when(productRepository.findByUuid(uuid)).thenReturn(Optional.empty());

        assertThrows(ProductNotFoundException.class,
                () -> service.updateProduct(DiagonAlleyUpdateProductRequestDTO.builder().uuid(uuid).build()));

        verify(productRepository, never()).save(any());
    }

    // ---- getProductByKeywords ----

    @Test
    void getProductByKeywords_searchesEachWordAsATagAndMapsResults() {
        ProductDocument document = ProductDocument.builder()
                .productName("Elder Wand")
                .productPrice(5000.0)
                .tags(List.of("wand", "rare"))
                .build();
        when(elasticRepository.findProductByTagsEquals(List.of("wand", "rare"))).thenReturn(List.of(document));

        DiagonAlleyGetProductsResponseDTO response = service.getProductByKeywords("wand rare");

        assertEquals(1, response.getDiagonAlleyGetProductResponseDTOList().size());
        assertEquals("Elder Wand", response.getDiagonAlleyGetProductResponseDTOList().get(0).getName());
    }

    @Test
    void getProductByKeywords_throwsWhenNothingFound() {
        when(elasticRepository.findProductByTagsEquals(List.of("dragon"))).thenReturn(List.of());

        assertThrows(ProductNotFoundException.class, () -> service.getProductByKeywords("dragon"));
    }

    // ---- deleteProduct ----

    @Test
    void deleteProduct_marksProductDeletedAndPublishesDeleteEvent() {
        ProductJpaEntity product = existingProduct();
        when(productRepository.findByUuid(product.getUuid())).thenReturn(Optional.of(product));

        DiagonAlleyDeleteProductResponseDTO response =
                service.deleteProduct(DiagonAlleyDeleteProductRequestDTO.builder().uuid(product.getUuid()).build());

        assertTrue(product.isDeleted());
        verify(productRepository).save(product);
        verify(outboxEventPublisher).publishOutboxDeleteEvent(product.getUuid());
        assertEquals(200, response.getStatusCode());
    }

    @Test
    void deleteProduct_throwsWhenProductNotFound() {
        UUID uuid = UUID.randomUUID();
        when(productRepository.findByUuid(uuid)).thenReturn(Optional.empty());

        assertThrows(ProductNotFoundException.class,
                () -> service.deleteProduct(DiagonAlleyDeleteProductRequestDTO.builder().uuid(uuid).build()));

        verify(productRepository, never()).save(any());
        verify(outboxEventPublisher, never()).publishOutboxDeleteEvent(any());
    }

    @Test
    void deleteProduct_throwsWhenAlreadyDeleted() {
        ProductJpaEntity product = existingProduct();
        product.setDeleted(true);
        when(productRepository.findByUuid(product.getUuid())).thenReturn(Optional.of(product));

        assertThrows(ProductAlreadyDeletedException.class,
                () -> service.deleteProduct(DiagonAlleyDeleteProductRequestDTO.builder().uuid(product.getUuid()).build()));

        verify(productRepository, never()).save(any());
        verify(outboxEventPublisher, never()).publishOutboxDeleteEvent(any());
    }

    private void arrangeSuccessfulAdd() {
        when(productRepository.findByName("Elder Wand")).thenReturn(Optional.empty());
        when(categoryRepository.findByName("Wands")).thenReturn(Optional.of(ProductCategory.builder().name("Wands").build()));
        when(productRepository.save(any(ProductJpaEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(outboxRepository.save(any(Outbox.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private DiagonAlleyCreateProductRequestDTO productRequest(List<String> tags) {
        return productRequest(tags, null);
    }

    private DiagonAlleyCreateProductRequestDTO productRequest(List<String> tags, Integer stock) {
        return new DiagonAlleyCreateProductRequestDTO(
                "Elder Wand", "Unbeatable", "Ollivanders", "Wands",
                5000.0, 10.0, "https://example.com/wand.png", tags, 4.5, stock);
    }

    private ProductJpaEntity existingProduct() {
        return ProductJpaEntity.builder()
                .uuid(UUID.randomUUID())
                .name("Elder Wand")
                .description("Old text")
                .imageURL("https://example.com/old.png")
                .price(Price.builder().amount(5000.0).discount(10.0).build())
                .manufacturer(Manufacturer.builder().name("Ollivanders").build())
                .tags(new ArrayList<>(List.of("wand")))
                .rating(4.5)
                .build();
    }

    // ---- getSellingPrice ----

    private ProductJpaEntity productWithPrice(UUID uuid, double amount, double discount, boolean deleted) {
        return ProductJpaEntity.builder()
                .uuid(uuid)
                .isDeleted(deleted)
                .price(Price.builder().amount(amount).discount(discount).build())
                .build();
    }

    @ParameterizedTest
    @CsvSource({
            "200.0,   10.0, 180.0",
            "100.0,    0.0, 100.0",
            "100.0,  100.0,   0.0",
            "99.99,   15.0,  84.99",
            // 5.025 exactly: half-up gives 5.03, where binary doubles would give 5.02
            "10.05,   50.0,   5.03",
            "19.99,   33.0,  13.39"
    })
    void getSellingPrice_appliesTheDiscountPercentageRoundedHalfUp(double amount, double discount, double expected) {
        UUID uuid = UUID.randomUUID();
        when(productRepository.findByUuid(uuid)).thenReturn(Optional.of(productWithPrice(uuid, amount, discount, false)));

        assertEquals(expected, service.getSellingPrice(uuid.toString()));
    }

    @Test
    void getSellingPrice_throwsWhenProductIsUnknown() {
        UUID uuid = UUID.randomUUID();
        when(productRepository.findByUuid(uuid)).thenReturn(Optional.empty());

        assertThrows(ProductNotFoundException.class, () -> service.getSellingPrice(uuid.toString()));
    }

    @Test
    void getSellingPrice_throwsWhenProductIsDeleted() {
        UUID uuid = UUID.randomUUID();
        when(productRepository.findByUuid(uuid)).thenReturn(Optional.of(productWithPrice(uuid, 10.0, 0.0, true)));

        assertThrows(ProductNotFoundException.class, () -> service.getSellingPrice(uuid.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "", " "})
    void getSellingPrice_throwsWhenIdIsMalformed(String id) {
        assertThrows(ProductNotFoundException.class, () -> service.getSellingPrice(id));
        verify(productRepository, never()).findByUuid(any());
    }

    @Test
    void getSellingPrice_throwsWhenIdIsMissing() {
        assertThrows(ProductNotFoundException.class, () -> service.getSellingPrice(null));
    }

    // ---- findProductName ----

    @Test
    void findProductName_returnsTheNameEvenOfADeletedProduct() {
        UUID uuid = UUID.randomUUID();
        ProductJpaEntity deleted = productWithPrice(uuid, 10.0, 0.0, true);
        deleted.setName("Elder Wand");
        when(productRepository.findByUuid(uuid)).thenReturn(Optional.of(deleted));

        assertEquals(Optional.of("Elder Wand"), service.findProductName(uuid.toString()));
    }

    @Test
    void findProductName_isEmptyForAnUnknownProduct() {
        UUID uuid = UUID.randomUUID();
        when(productRepository.findByUuid(uuid)).thenReturn(Optional.empty());

        assertEquals(Optional.empty(), service.findProductName(uuid.toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "", " "})
    void findProductName_isEmptyForAMalformedId(String id) {
        assertEquals(Optional.empty(), service.findProductName(id));
        verify(productRepository, never()).findByUuid(any());
    }
}
