package com.mediaimporter.transmission;

import com.mediaimporter.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(20)
public class TransmissionSessionInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TransmissionSessionInitializer.class);

    private final AppProperties properties;
    private final TransmissionClient client;

    public TransmissionSessionInitializer(AppProperties properties, TransmissionClient client) {
        this.properties = properties;
        this.client = client;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.transmission().configureSession()) {
            return;
        }
        try {
            client.configureSession(
                    properties.transmission().sessionDownloadDir(),
                    properties.transmission().sessionIncompleteDir());
        } catch (TransmissionException e) {
            // Transmission may still be starting; the scheduler will surface
            // connectivity problems through job failures and system status.
            log.warn("Could not configure Transmission session yet: {}", e.getMessage());
        }
    }
}
