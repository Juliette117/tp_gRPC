package com.example.shop.catalog;

import com.example.shop.proto.catalog.v1.CatalogServiceGrpc;
import com.example.shop.proto.catalog.v1.Category;
import com.example.shop.proto.catalog.v1.GetProductRequest;
import com.example.shop.proto.catalog.v1.ListProductsRequest;
import com.example.shop.proto.catalog.v1.Product;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

@GrpcService
public class CatalogGrpcService extends CatalogServiceGrpc.CatalogServiceImplBase {

    private final ProductRepository products;

    public CatalogGrpcService(ProductRepository products) {
        this.products = products;
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<Product> responseObserver) {
        if (request.getSku().isBlank()) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Le SKU (Stock Keeping Units) doit être renseigné.")
                    .asRuntimeException());
            return;
        }

        var product = products.findBySku(request.getSku());
        if (product.isEmpty()) {
            responseObserver.onError(Status.NOT_FOUND
                    .withDescription("Produit introuvable : " + request.getSku())
                    .asRuntimeException());
            return;
        }

        responseObserver.onNext(product.get());
        responseObserver.onCompleted();
    }

    @Override
    public void listProducts(ListProductsRequest request, StreamObserver<Product> responseObserver) {
        var category = request.getCategory();
        if (category == Category.UNRECOGNIZED) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Catégorie inconnue.")
                    .asRuntimeException());
            return;
        }

        products.findAll().stream()
                .filter(product -> category == Category.CATEGORY_UNSPECIFIED || product.getCategory() == category)
                .forEach(responseObserver::onNext);
        responseObserver.onCompleted();
    }
}
