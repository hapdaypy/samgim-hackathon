package com.samgim.chat;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class VideoController {
    private final VideoService videos;

    VideoController(VideoService videos) {
        this.videos = videos;
    }

    @PostMapping("/videos")
    @ResponseStatus(HttpStatus.CREATED)
    VideoResponse upload(@AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file,
                         @RequestParam(required = false) Integer durationMs) {
        var video = videos.upload(Long.parseLong(jwt.getSubject()), file, durationMs);
        return new VideoResponse(video.id(), video.fileName(), video.durationMs(), video.sizeBytes());
    }

    // 잘못된 값도 400이 아니라 404가 되도록 모두 문자열로 받는다.
    @GetMapping("/media/videos/{videoId}")
    ResponseEntity<Resource> content(@PathVariable String videoId,
                                     @RequestParam(required = false) String expires,
                                     @RequestParam(required = false) String sig) {
        var content = videos.content(videoId, expires, sig);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.contentType()))
                .body(new FileSystemResource(content.path()));
    }

    record VideoResponse(long id, String fileName, int durationMs, long sizeBytes) {}
}
