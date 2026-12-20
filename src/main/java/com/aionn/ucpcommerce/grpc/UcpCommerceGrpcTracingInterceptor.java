package com.aionn.ucpcommerce.grpc;

import io.grpc.ForwardingServerCall;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Extracts W3C trace context from incoming UCP commerce gRPC metadata and keeps
 * the server span current while the request listener runs, so the internal HTTP
 * boundary call can forward traceparent to the ordering HTTP endpoint.
 */
public final class UcpCommerceGrpcTracingInterceptor implements ServerInterceptor {

    private static final TextMapGetter<Metadata> METADATA_GETTER = new TextMapGetter<>() {
        @Override
        public Iterable<String> keys(Metadata carrier) {
            return carrier == null ? Set.of() : carrier.keys();
        }

        @Override
        public String get(Metadata carrier, String key) {
            if (carrier == null || key == null || key.isBlank()) {
                return null;
            }
            return carrier.get(Metadata.Key.of(key.toLowerCase(Locale.ROOT),
                    Metadata.ASCII_STRING_MARSHALLER));
        }
    };

    private final Tracer tracer;

    public UcpCommerceGrpcTracingInterceptor(OpenTelemetry openTelemetry) {
        OpenTelemetry otel = openTelemetry == null ? OpenTelemetry.noop() : openTelemetry;
        this.tracer = otel.getTracer("com.aionn.ordering.ucp-grpc");
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next) {
        Context parent = W3CTraceContextPropagator.getInstance()
                .extract(Context.current(), headers, METADATA_GETTER);
        Span span = tracer.spanBuilder(call.getMethodDescriptor().getFullMethodName())
                .setSpanKind(SpanKind.SERVER)
                .setParent(parent)
                .startSpan();
        Context context = parent.with(span);
        AtomicBoolean ended = new AtomicBoolean(false);

        ServerCall<ReqT, RespT> tracedCall = new ForwardingServerCall.SimpleForwardingServerCall<>(call) {
            @Override
            public void close(Status status, Metadata trailers) {
                try {
                    super.close(status, trailers);
                } finally {
                    finishSpan(span, ended, status, null);
                }
            }
        };

        ServerCall.Listener<ReqT> delegate;
        try (Scope ignored = context.makeCurrent()) {
            delegate = next.startCall(tracedCall, headers);
        } catch (RuntimeException ex) {
            finishSpan(span, ended, Status.INTERNAL, ex);
            throw ex;
        }

        return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(delegate) {
            @Override
            public void onMessage(ReqT message) {
                try (Scope ignored = context.makeCurrent()) {
                    super.onMessage(message);
                }
            }

            @Override
            public void onHalfClose() {
                try (Scope ignored = context.makeCurrent()) {
                    super.onHalfClose();
                }
            }

            @Override
            public void onCancel() {
                try {
                    try (Scope ignored = context.makeCurrent()) {
                        super.onCancel();
                    }
                } finally {
                    finishSpan(span, ended, Status.CANCELLED, null);
                }
            }

            @Override
            public void onComplete() {
                try (Scope ignored = context.makeCurrent()) {
                    super.onComplete();
                }
            }

            @Override
            public void onReady() {
                try (Scope ignored = context.makeCurrent()) {
                    super.onReady();
                }
            }
        };
    }

    private static void finishSpan(Span span, AtomicBoolean ended, Status status, Throwable cause) {
        if (!ended.compareAndSet(false, true)) {
            return;
        }
        if (cause != null) {
            span.recordException(cause);
            span.setStatus(StatusCode.ERROR, cause.getClass().getSimpleName());
        } else if (status != null && status.isOk()) {
            span.setStatus(StatusCode.OK);
        } else if (status != null) {
            span.setStatus(StatusCode.ERROR, status.getDescription() == null
                    ? status.getCode().name() : status.getDescription());
            if (status.getCause() != null) {
                span.recordException(status.getCause());
            }
        }
        span.end();
    }
}
