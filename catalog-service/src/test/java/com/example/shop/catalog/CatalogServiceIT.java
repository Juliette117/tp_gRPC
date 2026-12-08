package com.example.shop.catalog;

import com.example.shop.proto.catalog.v1.CatalogServiceGrpc;
import com.example.shop.proto.catalog.v1.Category;
import com.example.shop.proto.catalog.v1.GetProductRequest;
import com.example.shop.proto.catalog.v1.ListProductsRequest;
import com.example.shop.proto.catalog.v1.Product;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.reflection.v1.ServerReflectionGrpc;
import io.grpc.reflection.v1.ServerReflectionRequest;
import io.grpc.reflection.v1.ServerReflectionResponse;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.grpc.client.ImportGrpcClients;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureTestGrpcTransport
@ImportGrpcClients(types = {
        CatalogServiceGrpc.CatalogServiceBlockingStub.class,
        ServerReflectionGrpc.ServerReflectionStub.class
})
@ExtendWith(OutputCaptureExtension.class)
class CatalogServiceIT {

    @Autowired
    private CatalogServiceGrpc.CatalogServiceBlockingStub catalog;

    @Autowired
    private ServerReflectionGrpc.ServerReflectionStub reflection;

    @Test
    void getsAnExistingProduct() {
        var product = catalog.getProduct(GetProductRequest.newBuilder().setSku("BOOK-001").build());

        assertThat(product.getSku()).isEqualTo("BOOK-001");
        assertThat(product.getName()).isEqualTo("Clean Architecture");
        assertThat(product.getDescription()).isNotBlank();
        assertThat(product.getCategory()).isEqualTo(Category.CATEGORY_BOOK);
        assertThat(product.getPrice().getAmountCents()).isEqualTo(3290);
        assertThat(product.getPrice().getCurrency()).isEqualTo("EUR");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t"})
    void rejectsBlankSkus(String sku) {
        var error = assertThrows(StatusRuntimeException.class,
                () -> catalog.getProduct(GetProductRequest.newBuilder().setSku(sku).build()));

        assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void reportsAnUnknownProduct() {
        var error = assertThrows(StatusRuntimeException.class,
                () -> catalog.getProduct(GetProductRequest.newBuilder().setSku("UNKNOWN").build()));

        assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND);
        assertThat(error.getStatus().getDescription()).contains("UNKNOWN");
    }

    @Test
    void streamsTheFiveInitialProductsWithTheirExactPrices() {
        var products = listProducts(ListProductsRequest.getDefaultInstance());

        assertThat(products)
                .extracting(Product::getSku, Product::getName, Product::getCategory,
                        product -> product.getPrice().getAmountCents())
                .containsExactly(
                        tuple("BOOK-001", "Clean Architecture", Category.CATEGORY_BOOK, 3290L),
                        tuple("BOOK-002", "Designing Data-Intensive Applications", Category.CATEGORY_BOOK, 4590L),
                        tuple("ELEC-001", "Clavier mécanique", Category.CATEGORY_ELECTRONICS, 8990L),
                        tuple("ELEC-002", "Souris sans fil", Category.CATEGORY_ELECTRONICS, 2990L),
                        tuple("CLOT-001", "Sweat", Category.CATEGORY_CLOTHING, 3900L));
        assertThat(products).allSatisfy(product -> {
            assertThat(product.getDescription()).isNotBlank();
            assertThat(product.getPrice().getCurrency()).isEqualTo("EUR");
        });
    }

    @ParameterizedTest
    @CsvSource({"CATEGORY_BOOK, 2", "CATEGORY_ELECTRONICS, 2", "CATEGORY_CLOTHING, 1"})
    void filtersProductsByCategory(Category category, int expectedCount) {
        var products = listProducts(ListProductsRequest.newBuilder().setCategory(category).build());

        assertThat(products).hasSize(expectedCount)
                .allSatisfy(product -> assertThat(product.getCategory()).isEqualTo(category));
    }

    @Test
    void treatsTheUnspecifiedCategoryAsNoFilter() {
        var products = listProducts(ListProductsRequest.newBuilder()
                .setCategory(Category.CATEGORY_UNSPECIFIED).build());

        assertThat(products).hasSize(5);
    }

    @Test
    void rejectsAnUnknownCategory() {
        var error = assertThrows(StatusRuntimeException.class,
                () -> listProducts(ListProductsRequest.newBuilder().setCategoryValue(999).build()));

        assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void logsTheMethodStatusAndDurationForUnarySuccessAndFailure(CapturedOutput output) {
        catalog.getProduct(GetProductRequest.newBuilder().setSku("BOOK-001").build());
        assertThrows(StatusRuntimeException.class,
                () -> catalog.getProduct(GetProductRequest.newBuilder().setSku("UNKNOWN").build()));
        assertThrows(StatusRuntimeException.class,
                () -> catalog.getProduct(GetProductRequest.getDefaultInstance()));

        assertThat(output.getOut())
                .containsPattern("method=shop\\.catalog\\.v1\\.CatalogService/GetProduct code=OK duration_ms=\\d+")
                .containsPattern("method=shop\\.catalog\\.v1\\.CatalogService/GetProduct code=NOT_FOUND duration_ms=\\d+")
                .containsPattern("method=shop\\.catalog\\.v1\\.CatalogService/GetProduct code=INVALID_ARGUMENT duration_ms=\\d+");
    }

    @Test
    void logsTheFinalStatusOfStreamingCalls(CapturedOutput output) {
        listProducts(ListProductsRequest.getDefaultInstance());
        assertThrows(StatusRuntimeException.class,
                () -> listProducts(ListProductsRequest.newBuilder().setCategoryValue(999).build()));

        assertThat(output.getOut())
                .containsPattern("method=shop\\.catalog\\.v1\\.CatalogService/ListProducts code=OK duration_ms=\\d+")
                .containsPattern("method=shop\\.catalog\\.v1\\.CatalogService/ListProducts code=INVALID_ARGUMENT duration_ms=\\d+");
    }

    @Test
    void exposesTheCatalogThroughReflection() throws Exception {
        var response = reflect(ServerReflectionRequest.newBuilder().setListServices("").build());

        assertThat(response.hasErrorResponse()).isFalse();
        assertThat(response.getListServicesResponse().getServiceList())
                .extracting(service -> service.getName())
                .contains("shop.catalog.v1.CatalogService");
    }

    @Test
    void exposesTheContractThroughReflectionWithoutProtoFilesOnTheClient() throws Exception {
        var response = reflect(ServerReflectionRequest.newBuilder()
                .setFileContainingSymbol("shop.catalog.v1.CatalogService").build());

        assertThat(response.hasErrorResponse()).isFalse();
        assertThat(response.getFileDescriptorResponse().getFileDescriptorProtoList()).isNotEmpty();
    }

    private List<Product> listProducts(ListProductsRequest request) {
        var products = new ArrayList<Product>();
        catalog.listProducts(request).forEachRemaining(products::add);
        return products;
    }

    private ServerReflectionResponse reflect(ServerReflectionRequest request) throws Exception {
        var result = new CompletableFuture<ServerReflectionResponse>();
        var requests = reflection.serverReflectionInfo(new StreamObserver<ServerReflectionResponse>() {
            @Override
            public void onNext(ServerReflectionResponse response) {
                result.complete(response);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override
            public void onCompleted() {
            }
        });
        requests.onNext(request);
        requests.onCompleted();
        return result.get(5, TimeUnit.SECONDS);
    }
}
