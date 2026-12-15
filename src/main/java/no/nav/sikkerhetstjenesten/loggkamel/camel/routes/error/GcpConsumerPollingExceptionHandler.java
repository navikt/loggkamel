package no.nav.sikkerhetstjenesten.loggkamel.camel.routes.error;

import com.google.cloud.storage.StorageException;
import org.apache.camel.Exchange;
import org.apache.camel.spi.ExceptionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import static org.apache.camel.component.google.storage.GoogleCloudStorageConstants.OBJECT_NAME;

/**
 * Reports polling errors outside the route's exception handling. Only an object-specific 404 is an
 * expected competing-consumer race; a listing 404 can mean that the bucket does not exist.
 */
@Component("gcpConsumerPollingExceptionHandler")
public class GcpConsumerPollingExceptionHandler implements ExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GcpConsumerPollingExceptionHandler.class);
    private static final int HTTP_NOT_FOUND = 404;

    @Override
    public void handleException(Throwable exception) {
        handleException("Exception without message or exchange information provided", null, exception);
    }

    @Override
    public void handleException(String message, Throwable exception) {
        handleException(message, null, exception);
    }

    @Override
    public void handleException(String message, Exchange exchange, Throwable exception) {
        StorageException storageException = findStorageException(exception);

        if (storageException != null && storageException.getCode() == HTTP_NOT_FOUND
                && exchange != null && exchange.getMessage().getHeader(OBJECT_NAME) != null) {
            log.debug(
                "Object disappeared during GCS consumption, likely deleted by a competing instance. Component message: {}",
                message
            );
        } else {
            log.warn(
                "Unexpected exception during GCS consumer polling: {}",
                message,
                exception
            );
        }
    }

    private StorageException findStorageException(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof StorageException storageException) {
                return storageException;
            }
            current = current.getCause();
        }
        return null;
    }
}
