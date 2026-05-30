# url-shortener

A URL shortening service built with performance in mind. The redirect path — the most frequent operation — is cache-first: Redis is checked before MySQL, keeping latency low even under load. Every redirect is tracked for analytics.

## Architecture

```
┌─────────────┐   POST /api/v1/urls     ┌──────────────────┐
│ REST Client │ ───────────────────────▶│  Spring Boot API  │
│             │   GET /{code}           │                   │
│             │ ───────────────────────▶│  :8080            │
└─────────────┘                         └────────┬──────────┘
                                                 │
                              ┌──────────────────┼──────────────────┐
                              ▼                  ▼                  ▼
                    ┌──────────────┐   ┌──────────────┐  ┌──────────────────┐
                    │  Redis Cache │   │    MySQL      │  │  Click Analytics │
                    │  (TTL: 24h)  │   │  (source of   │  │  (clicks by day) │
                    │              │   │   truth)      │  │                  │
                    └──────────────┘   └──────────────┘  └──────────────────┘
```

**Redirect flow:**
1. Check Redis for the code → **cache HIT**: redirect immediately, record click
2. Cache MISS → query MySQL → repopulate Redis → redirect, record click

## Why Redis as a cache layer?

The redirect endpoint (`GET /{code}`) is by far the most called operation. Without caching, every redirect hits MySQL — which is unnecessary for popular URLs that get thousands of hits.

By caching resolved URLs in Redis with a 24-hour TTL:
- Repeated redirects cost ~1ms (Redis) instead of ~10-20ms (MySQL query)
- MySQL load drops significantly for popular links
- Cache is warmed on creation, so the first redirect is also fast

Trade-off: a URL updated in MySQL won't reflect in Redis until TTL expires (eventual consistency). For a URL shortener this is acceptable — short URLs don't change after creation.

## Tech Stack

| Layer | Technology |
|---|---|
| API | Java 17 / Spring Boot 3 |
| Cache | Redis 7 (TTL-based) |
| Persistence | MySQL 8 + Spring Data JPA |
| Infrastructure | Docker / Docker Compose |

## Getting started

**Requirements:** Docker and Docker Compose.

```bash
git clone https://github.com/JeronimoBazAh/url-shortener.git
cd url-shortener
docker compose up --build
```

API available at `http://localhost:8080`

## API Reference

### Shorten a URL

```http
POST /api/v1/urls
Content-Type: application/json

{
  "url": "https://www.example.com/some/very/long/path",
  "expiresInDays": 30
}
```

**Response `201 Created`:**
```json
{
  "code": "aB3xK9z",
  "shortUrl": "http://localhost:8080/aB3xK9z",
  "originalUrl": "https://www.example.com/some/very/long/path",
  "createdAt": "2026-01-15T10:00:00",
  "expiresAt": "2026-02-14T10:00:00"
}
```

### Redirect

```http
GET /aB3xK9z
→ 302 https://www.example.com/some/very/long/path
```

### Analytics

```http
GET /api/v1/urls/aB3xK9z/stats
```

**Response:**
```json
{
  "code": "aB3xK9z",
  "originalUrl": "https://www.example.com/some/very/long/path",
  "totalClicks": 142,
  "createdAt": "2026-01-15T10:00:00",
  "lastAccessedAt": "2026-01-20T15:32:00",
  "clicksByDay": {
    "2026-01-20": 54,
    "2026-01-19": 38,
    "2026-01-18": 50
  }
}
```

## Try it out

```bash
# Shorten a URL
curl -X POST http://localhost:8080/api/v1/urls \
  -H "Content-Type: application/json" \
  -d '{"url": "https://github.com/JeronimoBazAh"}'

# Use the code from the response to redirect
curl -L http://localhost:8080/{code}

# Check analytics
curl http://localhost:8080/api/v1/urls/{code}/stats
```

## What I'd add for production

- Custom aliases (`/api/v1/urls` with a custom `code` field)
- Rate limiting per IP to prevent abuse
- User accounts to manage and delete links
- Cache invalidation endpoint for admin use
- Prometheus metrics on cache hit/miss ratio
- Geolocation tracking per click

## Author

Jeronimo Bazan Ahumada — [linkedin.com/in/jeronimobazanahumada](https://linkedin.com/in/jeronimobazanahumada)
