package no.nav.sikkerhetstjenesten.loggkamel.camel.routes;

import no.nav.sikkerhetstjenesten.loggkamel.camel.processor.consumer.InputStreamReader;
import no.nav.sikkerhetstjenesten.loggkamel.camel.processor.consumer.NativeLogPacketConsumerProcessor;
import no.nav.sikkerhetstjenesten.loggkamel.camel.routes.consumer.GCPNativeLogPacketConsumer;
import no.nav.sikkerhetstjenesten.loggkamel.camel.routes.error.RouteConfigurationIdResolver;
import org.apache.camel.Processor;
import org.apache.camel.builder.AdviceWith;
import org.apache.camel.component.google.storage.GoogleCloudStorageOperations;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static no.nav.sikkerhetstjenesten.loggkamel.camel.LoggkamelHeaders.LOG_FILENAME;
import static org.apache.camel.component.google.storage.GoogleCloudStorageConstants.OBJECT_NAME;
import static org.apache.camel.component.google.storage.GoogleCloudStorageConstants.OPERATION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@ExtendWith(MockitoExtension.class)
class GCPNativeLogPacketConsumerRouteTest {

    private static final String POLLING_URI = "first-page-storage:packet-bucket?pageSize=100";
    private static final String STORAGE_URI = "google-storage:packet-bucket";

    @Mock
    NativeLogPacketConsumerProcessor consumerProcessor;
    @Mock
    InputStreamReader inputStreamReader;
    @Mock
    RouteConfigurationIdResolver routeConfigurationIdResolver;
    @Mock
    Processor routeProcessor;

    DefaultCamelContext context;
    MockEndpoint storage;
    GCPNativeLogPacketConsumer route;

    @BeforeEach
    void setUp() throws Exception {
        context = new DefaultCamelContext();
        storage = context.getEndpoint("mock:storage", MockEndpoint.class);
        context.addEndpoint(STORAGE_URI, storage);
        route = new GCPNativeLogPacketConsumer(consumerProcessor, inputStreamReader, routeConfigurationIdResolver) {
            @Override
            protected void configureConsumer(String uri, Processor filenameInitializer, Processor pendingWriter) {
                from(uri).routeId("packet").errorHandler(noErrorHandler()).process(routeProcessor);
            }
        };
        ReflectionTestUtils.setField(route, "logPacketConsumerUri", STORAGE_URI);
        ReflectionTestUtils.setField(route, "logPacketPollingUri", POLLING_URI);
        context.addRoutes(route);
    }

    @AfterEach
    void tearDown() throws Exception {
        context.close();
    }

    @Test
    void completion_doesNotDeleteSourceWhenExchangeFails() throws Exception {
        doThrow(new IllegalStateException("processing failed")).when(routeProcessor).process(any());
        storage.expectedMessageCount(0);

        send(exchange -> {});

        storage.assertIsSatisfied();
    }

    @Test
    void completion_doesNotDeleteSourceWhenKeepSourceFileIsTrue() throws Exception {
        storage.expectedMessageCount(0);

        send(exchange -> exchange.setProperty("keepSourceFile", true));

        storage.assertIsSatisfied();
    }

    @Test
    void completion_doesNotDeleteSourceWhenExchangeIsDuplicate() throws Exception {
        storage.expectedMessageCount(0);

        send(exchange -> exchange.getMessage().setHeader("CamelDuplicateMessage", true));

        storage.assertIsSatisfied();
    }

    @Test
    void completion_deletesSourceThroughStorageEndpointOnSuccessfulCompletion() throws Exception {
        storage.expectedMessageCount(1);
        storage.expectedHeaderReceived(OBJECT_NAME, "source.packet");
        storage.expectedHeaderReceived(OPERATION, GoogleCloudStorageOperations.deleteObject);
        storage.expectedBodiesReceived((Object) null);

        send(exchange -> {
            exchange.setProperty("keepSourceFile", false);
            exchange.getMessage().setHeader("CamelDuplicateMessage", false);
            exchange.getMessage().setHeader(LOG_FILENAME, "source.packet");
            exchange.getMessage().setHeader(OBJECT_NAME, "stale-name");
            exchange.getMessage().setBody("processed payload");
        });

        storage.assertIsSatisfied();
    }

    @Test
    void configure_usesPollingEndpointAsRouteInput() {
        assertEquals(POLLING_URI, route.getRouteCollection().getRoutes().getFirst().getInput().getEndpointUri());
    }

    private void send(Processor initializer) throws Exception {
        AdviceWith.adviceWith(context, "packet", advice -> advice.replaceFromWith("direct:poll"));
        context.start();
        try (var template = context.createProducerTemplate()) {
            template.send("direct:poll", initializer);
        }
    }
}
