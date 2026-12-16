package no.nav.sikkerhetstjenesten.loggkamel.camel.component.storage;

import com.google.api.gax.paging.Page;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.Storage;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangePropertyKey;
import org.apache.camel.Ordered;
import org.apache.camel.Processor;
import org.apache.camel.support.EmptyAsyncCallback;
import org.apache.camel.support.ScheduledBatchPollingConsumer;
import org.apache.camel.support.SynchronizationAdapter;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.apache.camel.component.google.storage.GoogleCloudStorageConstants.BUCKET_NAME;
import static org.apache.camel.component.google.storage.GoogleCloudStorageConstants.OBJECT_NAME;

public class FirstPageStorageConsumer extends ScheduledBatchPollingConsumer {

    private final FirstPageStorageEndpoint endpoint;
    private final Storage storage;
    private final Set<String> inProgress = ConcurrentHashMap.newKeySet();

    public FirstPageStorageConsumer(FirstPageStorageEndpoint endpoint, Processor processor,
                                   Storage storage) {
        super(endpoint, processor);
        this.endpoint = endpoint;
        this.storage = storage;
    }

    @Override
    protected int poll() throws Exception {
        shutdownRunningTask = null;
        pendingExchanges = 0;
        // A previous exchange may complete after listing starts but before its stale entry is inspected.
        Set<String> inProgressAtPollStart = Set.copyOf(inProgress);
        Queue<Object> exchanges = new ArrayDeque<>();
        try {
            Page<Blob> page = storage.list(endpoint.getBucketName(),
                    Storage.BlobListOption.pageSize(endpoint.getPageSize()));
            // Mark this consumer ready for Camel health checks once GCS responds successfully,
            // rather than waiting for potentially slow route processing during the first poll to finish.
            forceConsumerAsReady();
            for (Blob blob : page.getValues()) {
                String name = blob.getName();
                if (inProgressAtPollStart.contains(name) || !inProgress.add(name)) {
                    continue;
                }
                Exchange exchange = null;
                boolean queued = false;
                try {
                    exchange = createExchange(true);
                    exchange.getMessage().setBody(blob);
                    exchange.getMessage().setHeader(OBJECT_NAME, name);
                    exchange.getMessage().setHeader(BUCKET_NAME, endpoint.getBucketName());
                    exchanges.add(exchange);
                    queued = true;
                } finally {
                    if (!queued) {
                        inProgress.remove(name);
                        releaseExchange(exchange, false);
                    }
                }
            }
            return processBatch(exchanges);
        } finally {
            releaseUnprocessed(exchanges);
            pendingExchanges = 0;
        }
    }

    private void releaseUnprocessed(Queue<Object> exchanges) {
        while (!exchanges.isEmpty()) {
            Exchange exchange = (Exchange) exchanges.remove();
            inProgress.remove(exchange.getMessage().getHeader(OBJECT_NAME, String.class));
            releaseExchange(exchange, false);
        }
    }

    @Override
    public int processBatch(Queue<Object> exchanges) throws Exception {
        int total = exchanges.size();
        int dispatched = 0;
        while (!exchanges.isEmpty() && isBatchAllowed()) {
            Exchange exchange = (Exchange) exchanges.remove();
            String name = exchange.getMessage().getHeader(OBJECT_NAME, String.class);
            boolean submitted = false;
            try {
                exchange.setProperty(ExchangePropertyKey.BATCH_INDEX, dispatched);
                exchange.setProperty(ExchangePropertyKey.BATCH_SIZE, total);
                exchange.setProperty(ExchangePropertyKey.BATCH_COMPLETE, dispatched == total - 1);
                pendingExchanges = exchanges.size();
                exchange.getExchangeExtension().addOnCompletion(new SynchronizationAdapter() {
                    @Override
                    public int getOrder() {
                        // Give this completion callback the lowest priority so the filename remains inProgress
                        // until the route's completion-time deletion callback has finished, whether successful or not.
                        return Ordered.LOWEST;
                    }

                    @Override
                    public void onDone(Exchange completed) {
                        inProgress.remove(name);
                    }
                });
                defaultConsumerCallback(exchange, true);
                getAsyncProcessor().process(exchange, EmptyAsyncCallback.get());
                submitted = true;
                dispatched++;
            } finally {
                if (!submitted) {
                    inProgress.remove(name);
                    releaseExchange(exchange, false);
                }
            }
        }
        return dispatched;
    }

}
