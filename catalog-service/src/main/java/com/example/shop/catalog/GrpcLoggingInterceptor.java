package com.example.shop.catalog;

import io.grpc.ForwardingServerCall;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@GlobalServerInterceptor
public class GrpcLoggingInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(GrpcLoggingInterceptor.class);

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        var method = call.getMethodDescriptor().getFullMethodName();
        long startedAt = System.nanoTime();
        var logged = new AtomicBoolean();

        var loggingCall = new ForwardingServerCall.SimpleForwardingServerCall<ReqT, RespT>(call) {
            @Override
            public void close(Status status, Metadata trailers) {
                logOnce(method, status.getCode(), startedAt, logged);
                super.close(status, trailers);
            }
        };

        var listener = next.startCall(loggingCall, headers);
        return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(listener) {
            @Override
            public void onCancel() {
                logOnce(method, Status.Code.CANCELLED, startedAt, logged);
                super.onCancel();
            }
        };
    }

    private static void logOnce(String method, Status.Code code, long startedAt, AtomicBoolean logged) {
        if (logged.compareAndSet(false, true)) {
            long durationMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
            log.info("method={} code={} duration_ms={}", method, code, durationMillis);
        }
    }
}
