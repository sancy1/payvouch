package dev.payvouch.providers;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** TLS options validation: certificate validation cannot be disabled in production. */
class TlsOptionsTest {

    @Test
    void certificateValidationCannotBeDisabledInProduction() {
        TlsOptions options = new TlsOptions(false, false, "Production");
        assertThrows(IllegalStateException.class, options::validate);

        TlsOptions dev = new TlsOptions(false, false, "Development");
        assertDoesNotThrow(dev::validate); // allowed outside production
    }
}
