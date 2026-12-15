package no.nav.sikkerhetstjenesten.loggkamel.camel.component.storage;

import com.google.cloud.storage.Storage;
import org.apache.camel.Processor;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.spi.ExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class FirstPageStorageEndpointTest {

    private static final long CONFIGURED_POLL_DELAY_MS = 2345;
    private static final long DEFAULT_INITIAL_DELAY_MS = 1000;
    private static final long DEFAULT_POLL_DELAY_MS = 500;

    @Mock
    Storage storage;
    @Mock
    Processor processor;
    @Mock
    ExceptionHandler exceptionHandler;

    DefaultCamelContext context;
    FirstPageStorageEndpoint endpoint;

    @BeforeEach
    void setUp() {
        context = new DefaultCamelContext();
        FirstPageStorageComponent component = new FirstPageStorageComponent(storage);
        component.setCamelContext(context);
        endpoint = new FirstPageStorageEndpoint("first-page-storage:bucket", component, "bucket", storage);
    }

    @AfterEach
    void tearDown() throws Exception {
        context.close();
    }

    @Test
    void createConsumer_appliesConfiguredExceptionHandler() throws Exception {
        endpoint.setExceptionHandler(exceptionHandler);

        FirstPageStorageConsumer consumer = (FirstPageStorageConsumer) endpoint.createConsumer(processor);

        assertSame(exceptionHandler, consumer.getExceptionHandler());
    }

    @Test
    void createConsumer_appliesConfiguredPollDelay() throws Exception {
        endpoint.setDelay(CONFIGURED_POLL_DELAY_MS);

        FirstPageStorageConsumer consumer = (FirstPageStorageConsumer) endpoint.createConsumer(processor);

        assertEquals(CONFIGURED_POLL_DELAY_MS, consumer.getDelay());
    }

    @Test
    void createConsumer_usesDefaultInitialDelayWhenNotConfigured() throws Exception {
        FirstPageStorageConsumer consumer = (FirstPageStorageConsumer) endpoint.createConsumer(processor);

        assertEquals(DEFAULT_INITIAL_DELAY_MS, consumer.getInitialDelay());
    }

    @Test
    void createConsumer_usesDefaultFixedPollDelayWhenNotConfigured() throws Exception {
        FirstPageStorageConsumer consumer = (FirstPageStorageConsumer) endpoint.createConsumer(processor);

        assertEquals(DEFAULT_POLL_DELAY_MS, consumer.getDelay());
        assertTrue(consumer.isUseFixedDelay());
    }

    @Test
    void createProducer_rejectsProducerCreation() {
        assertThrows(UnsupportedOperationException.class, endpoint::createProducer);
    }

}
