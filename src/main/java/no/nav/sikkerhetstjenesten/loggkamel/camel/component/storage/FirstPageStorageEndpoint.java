package no.nav.sikkerhetstjenesten.loggkamel.camel.component.storage;

import com.google.cloud.storage.Storage;
import org.apache.camel.Consumer;
import org.apache.camel.Processor;
import org.apache.camel.Producer;
import org.apache.camel.support.ScheduledPollEndpoint;

public class FirstPageStorageEndpoint extends ScheduledPollEndpoint {

    private final String bucketName;
    private final Storage storage;
    private int pageSize = 100;

    public FirstPageStorageEndpoint(String uri, FirstPageStorageComponent component, String bucketName,
                                    Storage storage) {
        super(uri, component);
        this.bucketName = bucketName;
        this.storage = storage;
    }

    @Override
    public Consumer createConsumer(Processor processor) throws Exception {
        FirstPageStorageConsumer consumer = new FirstPageStorageConsumer(this, processor, storage);
        configureConsumer(consumer);
        return consumer;
    }

    @Override
    public Producer createProducer() {
        throw new UnsupportedOperationException("Use google-storage for storage operations; this endpoint only polls");
    }

    public String getBucketName() {
        return bucketName;
    }

    public int getPageSize() {
        return pageSize;
    }

    // Called reflexively by Camel, necessary even if it seems unused
    public void setPageSize(int pageSize) {
        if (pageSize < 1 || pageSize > 1000) {
            throw new IllegalArgumentException("Polling pageSize must be between 1 and 1000");
        }
        this.pageSize = pageSize;
    }

}
