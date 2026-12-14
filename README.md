# siren — PG 대행사 결제 플랫폼

Kotlin + Spring Boot 3.3 멀티모듈 모노레포. 서비스: `main-server`, `payment-service`, `llm-service`.
패키지 레이어링은 서비스별 `domain` / `application` / `infrastructure` / `presentation` (클린 아키텍처).

## 로컬 개발 환경

- JDK 17 필요. `brew install openjdk@17` 후 `~/.gradle/gradle.properties`에 아래처럼 고정(머신별 경로라 레포에는 커밋하지 않음):
  ```
  org.gradle.java.home=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
  ```
- DB/Redis/RabbitMQ는 `docker-compose up -d`로 기동.
- 스키마 마이그레이션은 Flyway (`payment-service/src/main/resources/db/migration`).

### Docker Desktop이 최신 버전일 때 Testcontainers 오류

Docker Engine 29 이상은 API 1.44 미만 클라이언트를 거부합니다. Testcontainers 1.x 라인에서는
**1.21.4 이상**을 써야 하고(이미 `payment-service/build.gradle.kts`에 반영), 그래도
`Could not find a valid Docker environment`가 나면 `~/.docker-java.properties`에 아래를 추가:
```
api.version=1.44
```
(머신별 로컬 설정이라 레포에는 포함하지 않음. GitHub Actions의 표준 Docker 환경에서는 보통 필요 없음.)

## 테스트

```
./gradlew :payment-service:test   # Testcontainers로 실제 Postgres에 대해 통합 테스트 포함 실행, Docker 필요
```
