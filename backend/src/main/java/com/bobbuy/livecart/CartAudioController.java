package com.bobbuy.livecart;

import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/cart/audio-transcription")
public class CartAudioController {
    private final CartVoiceTranscriptionService audio;

    public CartAudioController(CartVoiceTranscriptionService audio) {
        this.audio = audio;
    }

    @GetMapping
    public CartVoiceTranscriptionService.Capability capability() {
        return audio.capability();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CartVoiceTranscriptionService.Result transcribe(@RequestPart("audio") MultipartFile file,
                                                           @RequestParam double durationSeconds,
                                                           @RequestParam(required = false) String locale,
                                                           Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) throw new LiveCartException(401, "CART_UNAUTHENTICATED");
        return audio.transcribe(authentication.getName(), file, durationSeconds, locale);
    }
}
