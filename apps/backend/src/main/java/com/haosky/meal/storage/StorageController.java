package com.haosky.meal.storage;

import java.io.IOException;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController @RequestMapping("/api/admin/assets")
public class StorageController {
    private final StorageService storage;
    public StorageController(StorageService storage) { this.storage = storage; }
    @PostMapping @PreAuthorize("hasAuthority('PERM_DISH_MANAGE')")
    Map<String, String> upload(@RequestPart MultipartFile file) throws IOException {
        return Map.of("url", storage.upload(file.getOriginalFilename(), file.getContentType(), file.getSize(), file.getInputStream()));
    }
}
