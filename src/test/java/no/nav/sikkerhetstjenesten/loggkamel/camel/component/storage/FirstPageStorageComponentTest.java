package no.nav.sikkerhetstjenesten.loggkamel.camel.component.storage;

import com.google.cloud.storage.Storage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class FirstPageStorageComponentTest {

    @Mock
    Storage storage;

    @InjectMocks
    FirstPageStorageComponent component;

    @Test
    void createEndpoint_rejectsNullBucketName() {
        assertThrows(IllegalArgumentException.class,
                () -> component.createEndpoint("first-page-storage:", null, Map.of()));
    }

    @Test
    void createEndpoint_rejectsBlankBucketName() {
        assertThrows(IllegalArgumentException.class,
                () -> component.createEndpoint("first-page-storage:", " \t", Map.of()));
    }

    @Test
    void createEndpoint_rejectsBucketNameContainingObjectPath() {
        assertThrows(IllegalArgumentException.class,
                () -> component.createEndpoint("first-page-storage:bucket/object", "bucket/object", Map.of()));
    }

    @Test
    void createEndpoint_createsStorageEndpointForValidBucketName() {
        FirstPageStorageEndpoint endpoint = assertInstanceOf(FirstPageStorageEndpoint.class,
                component.createEndpoint("first-page-storage:bucket", "bucket", Map.of()));

        assertEquals("bucket", endpoint.getBucketName());
        assertEquals("first-page-storage:bucket", endpoint.getEndpointUri());
        assertSame(component, endpoint.getComponent());
    }
}
