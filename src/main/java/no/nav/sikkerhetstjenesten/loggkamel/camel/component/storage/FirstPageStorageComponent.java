package no.nav.sikkerhetstjenesten.loggkamel.camel.component.storage;

import com.google.cloud.storage.Storage;
import org.apache.camel.Endpoint;
import org.apache.camel.support.DefaultComponent;

import java.util.Map;

public class FirstPageStorageComponent extends DefaultComponent {

    private final Storage storage;

    public FirstPageStorageComponent(Storage storage) {
        this.storage = storage;
    }

    @Override
    protected Endpoint createEndpoint(String uri, String remaining, Map<String, Object> parameters) {
        if (remaining == null || remaining.isBlank() || remaining.contains("/")) {
            throw new IllegalArgumentException("A bucket name without a path is required");
        }
        return new FirstPageStorageEndpoint(uri, this, remaining, storage);
    }
}
