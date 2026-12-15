package no.nav.sikkerhetstjenesten.loggkamel.camel.component.storage;

import com.google.api.gax.paging.Page;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.Storage;
import org.apache.camel.AsyncProcessor;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangePropertyKey;
import org.apache.camel.Message;
import org.apache.camel.Ordered;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.spi.Synchronization;
import org.apache.camel.support.DefaultExchange;
import org.apache.camel.support.EmptyAsyncCallback;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

import static org.apache.camel.component.google.storage.GoogleCloudStorageConstants.BUCKET_NAME;
import static org.apache.camel.component.google.storage.GoogleCloudStorageConstants.OBJECT_NAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FirstPageStorageConsumerTest {

    private static final String TEST_BUCKET_NAME = "bucket";
    private static final String TEST_OBJECT_NAME = "object";
    private static final String FIRST_OBJECT_NAME = "first";
    private static final String SECOND_OBJECT_NAME = "second";
    private static final String RENAMED_OBJECT_NAME = "changed-by-route";

    @Mock
    Storage storage;
    @Mock
    Page<Blob> page;
    @Mock
    Blob blob;
    @Mock
    Blob otherBlob;
    @Mock
    AsyncProcessor processor;
    @Mock
    Exchange preparedExchange;
    @Mock
    Message preparedMessage;

    DefaultCamelContext context;
    FirstPageStorageEndpoint endpoint;
    FirstPageStorageConsumer consumer;

    @BeforeEach
    void setUp() {
        context = new DefaultCamelContext();
        FirstPageStorageComponent component = new FirstPageStorageComponent(storage);
        component.setCamelContext(context);
        endpoint = new FirstPageStorageEndpoint("first-page-storage:" + TEST_BUCKET_NAME, component, TEST_BUCKET_NAME, storage);
        consumer = spy(new FirstPageStorageConsumer(endpoint, processor, storage));
    }

    @AfterEach
    void tearDown() throws Exception {
        context.close();
    }

    @Test
    void poll_propagatesStorageListingFailure() {
        RuntimeException failure = new IllegalStateException("listing failed");
        when(storage.list(eq(TEST_BUCKET_NAME), any(Storage.BlobListOption.class))).thenThrow(failure);

        assertSame(failure, assertThrows(IllegalStateException.class, consumer::poll));
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 37})
    void poll_requestsConfiguredPageSizeWithoutPageToken(int pageSize) throws Exception {
        endpoint.setPageSize(pageSize);
        listObject();
        doReturn(0).when(consumer).processBatch(any());

        consumer.poll();

        verify(storage).list(TEST_BUCKET_NAME, Storage.BlobListOption.pageSize(pageSize));
        verify(page).getValues();
        verifyNoMoreInteractions(page);
    }

    @Test
    void poll_marksConsumerReadyAfterSuccessfulListing() {
        when(storage.list(eq(TEST_BUCKET_NAME), any(Storage.BlobListOption.class))).thenReturn(page);
        when(page.getValues()).thenThrow(new IllegalStateException("stop before preparing exchanges"));

        assertThrows(IllegalStateException.class, consumer::poll);

        assertTrue(consumer.isConsumerReady());
    }

    @Test
    void poll_passesEmptyQueueToProcessBatchWhenPageIsEmpty() throws Exception {
        when(storage.list(eq(TEST_BUCKET_NAME), any(Storage.BlobListOption.class))).thenReturn(page);
        when(page.getValues()).thenReturn(List.of());
        doReturn(0).when(consumer).processBatch(any());

        consumer.poll();

        verify(consumer).processBatch(argThat(Queue::isEmpty));
    }

    @Test
    void poll_skipsObjectOutstandingAtPollStartEvenIfItCompletesDuringListing() throws Exception {
        listObject();
        doReturn(true).when(consumer).isBatchAllowed();
        consumer.poll();
        Exchange outstanding = submittedExchange();
        Synchronization completion = outstanding.getExchangeExtension().handoverCompletions().getFirst();
        when(storage.list(eq(TEST_BUCKET_NAME), any(Storage.BlobListOption.class))).thenAnswer(invocation -> {
            completion.onComplete(outstanding);
            return page;
        });
        doAnswer(invocation -> {
            assertTrue(((Queue<?>) invocation.getArgument(0)).isEmpty());
            return 0;
        }).when(consumer).processBatch(any());

        consumer.poll();
    }

    @Test
    void poll_skipsObjectNameAlreadyQueuedDuringSamePoll() throws Exception {
        listObject();
        when(otherBlob.getName()).thenReturn(TEST_OBJECT_NAME);
        when(page.getValues()).thenReturn(List.of(blob, otherBlob));
        doAnswer(invocation -> {
            assertEquals(1, ((Queue<?>) invocation.getArgument(0)).size());
            return 0;
        }).when(consumer).processBatch(any());

        consumer.poll();
    }

    @Test
    void poll_releasesLocalReservationWhenExchangeCreationFails() throws Exception {
        listObject();
        Exchange retry = exchange(TEST_OBJECT_NAME);
        doThrow(new IllegalStateException("creation failed")).doReturn(retry)
                .when(consumer).createExchange(true);

        assertThrows(IllegalStateException.class, consumer::poll);
        doReturn(0).when(consumer).processBatch(any());
        consumer.poll();

        verify(consumer, times(2)).createExchange(true);
    }

    @Test
    void poll_releasesUnqueuedExchangeWhenMessagePreparationFails() throws Exception {
        listObject();
        doReturn(preparedExchange).when(consumer).createExchange(true);
        when(preparedExchange.getMessage()).thenReturn(preparedMessage);
        doThrow(new IllegalStateException("body failed")).when(preparedMessage).setBody(blob);
        doNothing().when(consumer).releaseExchange(preparedExchange, false);

        assertThrows(IllegalStateException.class, consumer::poll);

        verify(consumer).releaseExchange(preparedExchange, false);
    }

    @Test
    void poll_releasesEarlierQueuedExchangesWhenLaterObjectPreparationFails() throws Exception {
        listObject();
        when(page.getValues()).thenReturn(List.of(blob, otherBlob));
        when(otherBlob.getName()).thenReturn(SECOND_OBJECT_NAME);
        Exchange first = exchange(TEST_OBJECT_NAME);
        doReturn(first).doThrow(new IllegalStateException("second exchange failed"))
                .when(consumer).createExchange(true);

        assertThrows(IllegalStateException.class, consumer::poll);

        verify(consumer).releaseExchange(first, false);
    }

    @Test
    void poll_releasesQueuedExchangesWhenProcessBatchThrows() throws Exception {
        listObject();
        Exchange queued = exchange(TEST_OBJECT_NAME);
        doReturn(queued).when(consumer).createExchange(true);
        doThrow(new IllegalStateException("batch failed")).when(consumer).processBatch(any());

        assertThrows(IllegalStateException.class, consumer::poll);

        verify(consumer).releaseExchange(queued, false);
    }

    @Test
    void poll_releasesExchangesLeftQueuedByProcessBatch() throws Exception {
        listObject();
        Exchange queued = exchange(TEST_OBJECT_NAME);
        doReturn(queued).when(consumer).createExchange(true);
        doReturn(0).when(consumer).processBatch(any());

        consumer.poll();

        verify(consumer).releaseExchange(queued, false);
    }

    @Test
    void poll_createsSeparateExchangeForEachEligibleObject() throws Exception {
        listObject();
        when(otherBlob.getName()).thenReturn(SECOND_OBJECT_NAME);
        when(page.getValues()).thenReturn(List.of(blob, otherBlob));
        doAnswer(invocation -> {
            Object[] exchanges = ((Queue<?>) invocation.getArgument(0)).toArray();
            assertEquals(2, exchanges.length);
            assertNotSame(exchanges[0], exchanges[1]);
            return 0;
        }).when(consumer).processBatch(any());

        consumer.poll();
    }

    @Test
    void poll_setsListedBlobAsExchangeBody() throws Exception {
        listObject();
        doReturn(preparedExchange).when(consumer).createExchange(true);
        when(preparedExchange.getMessage()).thenReturn(preparedMessage);
        doThrow(new IllegalStateException("stop after body")).when(preparedMessage).setHeader(OBJECT_NAME, TEST_OBJECT_NAME);
        doNothing().when(consumer).releaseExchange(preparedExchange, false);

        assertThrows(IllegalStateException.class, consumer::poll);

        verify(preparedMessage).setBody(blob);
    }

    @ParameterizedTest
    @CsvSource({OBJECT_NAME + "," + TEST_OBJECT_NAME, BUCKET_NAME + "," + TEST_BUCKET_NAME})
    void poll_setsExpectedExchangeHeaders(String header, String expectedValue) throws Exception {
        listObject();
        doReturn(preparedExchange).when(consumer).createExchange(true);
        when(preparedExchange.getMessage()).thenReturn(preparedMessage);
        doNothing().when(preparedMessage).setHeader(OBJECT_NAME, TEST_OBJECT_NAME);
        doThrow(new IllegalStateException("stop before enqueueing")).when(preparedMessage).setHeader(BUCKET_NAME, TEST_BUCKET_NAME);
        doNothing().when(consumer).releaseExchange(preparedExchange, false);

        assertThrows(IllegalStateException.class, consumer::poll);

        verify(preparedMessage).setHeader(header, expectedValue);
    }

    @Test
    void poll_returnsProcessBatchResult() throws Exception {
        listObject();
        doReturn(23).when(consumer).processBatch(any());

        assertEquals(23, consumer.poll());
    }

    @Test
    void processBatch_returnsZeroWhenQueueIsEmpty() throws Exception {
        assertEquals(0, consumer.processBatch(new ArrayDeque<>()));
    }

    @Test
    void processBatch_leavesQueueUntouchedWhenBatchIsNotAllowed() throws Exception {
        Exchange exchange = exchange(TEST_OBJECT_NAME);
        Queue<Object> queue = queue(exchange);
        doReturn(false).when(consumer).isBatchAllowed();

        consumer.processBatch(queue);

        assertEquals(List.of(exchange), List.copyOf(queue));
    }

    @Test
    void processBatch_stopsBeforeNextExchangeWhenBatchBecomesDisallowed() throws Exception {
        Exchange second = exchange(SECOND_OBJECT_NAME);
        Queue<Object> queue = queue(exchange(FIRST_OBJECT_NAME), second);
        doReturn(true, false).when(consumer).isBatchAllowed();

        consumer.processBatch(queue);

        assertEquals(List.of(second), List.copyOf(queue));
    }

    @Test
    void processBatch_setsBatchSizeToOriginalQueueSize() throws Exception {
        Exchange first = exchange(FIRST_OBJECT_NAME);
        Exchange second = exchange(SECOND_OBJECT_NAME);
        doReturn(true).when(consumer).isBatchAllowed();

        consumer.processBatch(queue(first, second));

        assertEquals(2, first.getProperty(ExchangePropertyKey.BATCH_SIZE));
        assertEquals(2, second.getProperty(ExchangePropertyKey.BATCH_SIZE));
    }

    @Test
    void processBatch_marksNonFinalExchangeAsBatchIncomplete() throws Exception {
        Exchange first = exchange(FIRST_OBJECT_NAME);
        doReturn(true, false).when(consumer).isBatchAllowed();

        consumer.processBatch(queue(first, exchange(SECOND_OBJECT_NAME)));

        assertEquals(false, first.getProperty(ExchangePropertyKey.BATCH_COMPLETE));
    }

    @Test
    void processBatch_marksFinalExchangeAsBatchComplete() throws Exception {
        Exchange last = exchange("last");
        doReturn(true).when(consumer).isBatchAllowed();

        consumer.processBatch(queue(exchange(FIRST_OBJECT_NAME), last));

        assertEquals(true, last.getProperty(ExchangePropertyKey.BATCH_COMPLETE));
    }

    @Test
    void processBatch_registersTrackingCleanupWithLowestCompletionPriority() throws Exception {
        Exchange exchange = exchange(TEST_OBJECT_NAME);
        doReturn(true).when(consumer).isBatchAllowed();

        consumer.processBatch(queue(exchange));

        Synchronization completion = exchange.getExchangeExtension().handoverCompletions().getFirst();
        assertEquals(Ordered.LOWEST, assertInstanceOf(Ordered.class, completion).getOrder());
    }

    @Test
    void processBatch_releasesUnsubmittedExchangeWhenDispatchThrows() throws Exception {
        Exchange exchange = exchange(TEST_OBJECT_NAME);
        doReturn(true).when(consumer).isBatchAllowed();
        doThrow(new IllegalStateException("dispatch failed")).when(processor).process(eq(exchange), any());

        assertThrows(IllegalStateException.class, () -> consumer.processBatch(queue(exchange)));

        verify(consumer).releaseExchange(exchange, false);
    }

    @Test
    void processBatch_releasesLocalReservationWhenDispatchThrows() throws Exception {
        listObject();
        doReturn(true).when(consumer).isBatchAllowed();
        doThrow(new IllegalStateException("dispatch failed")).when(processor).process(any(), any());

        assertThrows(IllegalStateException.class, consumer::poll);
        doAnswer(invocation -> {
            assertEquals(1, ((Queue<?>) invocation.getArgument(0)).size());
            return 0;
        }).when(consumer).processBatch(any());

        consumer.poll();
    }

    @Test
    void processBatch_passesCurrentExchangeToRouteProcessor() throws Exception {
        Exchange exchange = exchange(TEST_OBJECT_NAME);
        doReturn(true).when(consumer).isBatchAllowed();

        consumer.processBatch(queue(exchange));

        verify(processor).process(exchange, EmptyAsyncCallback.get());
    }

    @Test
    void processBatch_completionCallbackReleasesLocalTrackingOnFailure() throws Exception {
        listObject();
        doReturn(true).when(consumer).isBatchAllowed();
        consumer.poll();
        Exchange exchange = submittedExchange();
        Synchronization completion = exchange.getExchangeExtension().handoverCompletions().getFirst();
        exchange.setException(new IllegalStateException("route failed"));
        exchange.getMessage().setHeader(OBJECT_NAME, RENAMED_OBJECT_NAME);

        completion.onFailure(exchange);

        assertObjectCanBeQueuedAgain();
    }

    @Test
    void processBatch_completionCallbackReleasesLocalTrackingOnSuccess() throws Exception {
        listObject();
        doReturn(true).when(consumer).isBatchAllowed();
        consumer.poll();
        Exchange exchange = submittedExchange();
        Synchronization completion = exchange.getExchangeExtension().handoverCompletions().getFirst();
        exchange.getMessage().setHeader(OBJECT_NAME, RENAMED_OBJECT_NAME);

        completion.onComplete(exchange);

        assertObjectCanBeQueuedAgain();
    }

    @Test
    void processBatch_returnsNumberOfSubmittedExchanges() throws Exception {
        doReturn(true, true, false).when(consumer).isBatchAllowed();

        assertEquals(2, consumer.processBatch(queue(exchange(FIRST_OBJECT_NAME), exchange(SECOND_OBJECT_NAME), exchange("third"))));
    }

    private void listObject() {
        when(storage.list(eq(TEST_BUCKET_NAME), any(Storage.BlobListOption.class))).thenReturn(page);
        when(page.getValues()).thenReturn(List.of(blob));
        when(blob.getName()).thenReturn(TEST_OBJECT_NAME);
    }

    private Exchange exchange(String name) {
        Exchange exchange = new DefaultExchange(context);
        exchange.getMessage().setHeader(OBJECT_NAME, name);
        return exchange;
    }

    private Queue<Object> queue(Exchange... exchanges) {
        return new ArrayDeque<>(List.of(exchanges));
    }

    private Exchange submittedExchange() {
        ArgumentCaptor<Exchange> captor = ArgumentCaptor.forClass(Exchange.class);
        verify(processor).process(captor.capture(), any());
        return captor.getValue();
    }

    private void assertObjectCanBeQueuedAgain() throws Exception {
        doAnswer(invocation -> {
            assertEquals(1, ((Queue<?>) invocation.getArgument(0)).size());
            return 0;
        }).when(consumer).processBatch(any());

        consumer.poll();
    }
}
