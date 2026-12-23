package com.samgim.media;

import com.samgim.common.NotFound;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PhotoMediaController {
    private final MediaStorage storage;

    PhotoMediaController(MediaStorage storage) {
        this.storage = storage;
    }

    @GetMapping("/media/photos/{photoKey}")
    ResponseEntity<Resource> photo(@PathVariable String photoKey) {
        var path = storage.findPhoto(photoKey).orElseThrow(NotFound::create);
        MediaType type = switch (photoKey.substring(photoKey.lastIndexOf('.') + 1)) {
            case "png" -> MediaType.IMAGE_PNG;
            case "webp" -> MediaType.parseMediaType("image/webp");
            default -> MediaType.IMAGE_JPEG;
        };
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CACHE_CONTROL, "public, max-age=31536000, immutable")
                .body(new FileSystemResource(path));
    }
}
