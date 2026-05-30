package com.urlshortener.service;

import com.urlshortener.dto.CreateUrlRequest;
import com.urlshortener.dto.StatsResponse;
import com.urlshortener.dto.UrlResponse;
import com.urlshortener.model.ClickEvent;
import com.urlshortener.model.ShortUrl;
import com.urlshortener.repository.ClickEventRepository;
import com.urlshortener.repository.ShortUrlRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class UrlService {

    private static final String CACHE_PREFIX = "url:";
    private static final long CACHE_TTL_HOURS = 24;
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final int CODE_LENGTH = 7;

    private final ShortUrlRepository shortUrlRepository;
    private final ClickEventRepository clickEventRepository;
    private final RedisTemplate<String, String> redisTemplate;

    @Value("${app.base-url:http://localhost:8080}")
    private String baseUrl;

    public UrlResponse create(CreateUrlRequest request) {
        String code = generateUniqueCode();

        ShortUrl shortUrl = ShortUrl.builder()
                .code(code)
                .originalUrl(request.getUrl())
                .totalClicks(0)
                .expiresAt(request.getExpiresInDays() != null
                        ? LocalDateTime.now().plusDays(request.getExpiresInDays())
                        : null)
                .build();

        shortUrlRepository.save(shortUrl);

        // Warm the cache immediately on creation
        cacheUrl(code, request.getUrl());
        log.info("Created short URL: {} -> {}", code, request.getUrl());

        return toResponse(shortUrl);
    }

    /**
     * Resolve a short code to its original URL.
     * Cache-first: checks Redis before hitting MySQL.
     * This is the hot path — must be as fast as possible.
     */
    @Transactional
    public String resolve(String code) {
        // 1. Check Redis cache
        String cached = redisTemplate.opsForValue().get(CACHE_PREFIX + code);
        if (cached != null) {
            log.debug("Cache HIT for code={}", code);
            recordClickAsync(code);
            return cached;
        }

        // 2. Cache MISS — go to MySQL
        log.debug("Cache MISS for code={}", code);
        ShortUrl shortUrl = shortUrlRepository.findByCode(code)
                .orElseThrow(() -> new RuntimeException("Short URL not found: " + code));

        if (shortUrl.isExpired()) {
            throw new RuntimeException("Short URL has expired: " + code);
        }

        // 3. Repopulate cache for next requests
        cacheUrl(code, shortUrl.getOriginalUrl());
        recordClickAsync(code);

        return shortUrl.getOriginalUrl();
    }

    public StatsResponse getStats(String code) {
        ShortUrl shortUrl = shortUrlRepository.findByCode(code)
                .orElseThrow(() -> new RuntimeException("Short URL not found: " + code));

        List<Object[]> rows = clickEventRepository.countClicksByDay(code);
        Map<String, Long> clicksByDay = new LinkedHashMap<>();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        for (Object[] row : rows) {
            clicksByDay.put(row[0].toString(), (Long) row[1]);
        }

        return StatsResponse.builder()
                .code(code)
                .originalUrl(shortUrl.getOriginalUrl())
                .totalClicks(shortUrl.getTotalClicks())
                .createdAt(shortUrl.getCreatedAt())
                .lastAccessedAt(shortUrl.getLastAccessedAt())
                .clicksByDay(clicksByDay)
                .build();
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private void cacheUrl(String code, String originalUrl) {
        redisTemplate.opsForValue().set(CACHE_PREFIX + code, originalUrl, CACHE_TTL_HOURS, TimeUnit.HOURS);
    }

    @Transactional
    protected void recordClickAsync(String code) {
        shortUrlRepository.incrementClicks(code, LocalDateTime.now());
        clickEventRepository.save(ClickEvent.builder().code(code).build());
    }

    private String generateUniqueCode() {
        Random random = new Random();
        String code;
        int attempts = 0;

        do {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            code = sb.toString();
            attempts++;

            if (attempts > 10) {
                throw new RuntimeException("Failed to generate unique code after 10 attempts");
            }
        } while (shortUrlRepository.existsByCode(code));

        return code;
    }

    private UrlResponse toResponse(ShortUrl s) {
        return UrlResponse.builder()
                .code(s.getCode())
                .shortUrl(baseUrl + "/" + s.getCode())
                .originalUrl(s.getOriginalUrl())
                .createdAt(s.getCreatedAt())
                .expiresAt(s.getExpiresAt())
                .build();
    }
}
