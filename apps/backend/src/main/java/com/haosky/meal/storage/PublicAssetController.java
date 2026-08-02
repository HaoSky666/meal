package com.haosky.meal.storage;

import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/assets")
public class PublicAssetController {
    private final StorageService storage;
    public PublicAssetController(StorageService storage) { this.storage = storage; }

    @GetMapping("/{*objectName}")
    ResponseEntity<byte[]> read(@PathVariable String objectName) {
        String normalized = objectName.startsWith("/") ? objectName.substring(1) : objectName;
        StorageService.StoredAsset asset = storage.read(normalized);
        MediaType mediaType = asset.contentType() == null ? MediaType.APPLICATION_OCTET_STREAM : MediaType.parseMediaType(asset.contentType());
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic()).contentType(mediaType).body(asset.content());
    }
}
