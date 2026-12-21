package com.courier.modules.shipment.infrastructure;

import com.courier.modules.shipment.application.storage.FileStoragePort;
import com.courier.shared.exception.BusinessRuleException;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Development-only storage: writes uploads to a local folder so POD flows can be exercised
 * on a laptop without an S3 bucket. Opt-in via {@code app.storage.local.enabled=true};
 * never enable it in production (files live on one machine's disk and are not served).
 */
@Slf4j
public class LocalDiskFileStorage implements FileStoragePort {

    private final Path root;

    public LocalDiskFileStorage(Path root) {
        this.root = root;
    }

    @Override
    public StoredFile upload(UploadRequest request) {
        String key = request.keyPrefix() + "/" + request.filename();
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root)) {
            throw new BusinessRuleException("Invalid storage key.");
        }
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, request.content());
        } catch (IOException e) {
            throw new BusinessRuleException("Could not store the file locally: " + e.getMessage());
        }
        log.info("Stored {} locally at {}", request.filename(), target);
        return new StoredFile(target.toUri().toString(), key);
    }

    @Override
    public String presignGet(String storedUrl, Duration ttl) {
        return storedUrl;
    }
}
