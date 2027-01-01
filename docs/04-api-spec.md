# 04. REST API 상세 명세

## 직원 현황·현장 업무 API

기본 경로는 /api/v1이며 Bearer 인증을 사용한다.

| 메서드와 경로 | 계약 |
|---|---|
| GET /operations/board | viewerTeamId, 매장별 현장 인원, 직원 카드. 권한에 맞지 않는 행과 타 매장 지원의 업무 상세를 제외한다. |
| POST /operations/tasks | workerId는 선택이고 title과 destination은 필수다. 본인 업무는 즉시 시작한다. 타인 업무는 관리 권한을 확인해 배정한다. |
| POST /operations/activities/{id}/transition | action은 START, ARRIVE, FINISH, RETURN, CANCEL이다. 도착과 복귀는 본인, 지원 종료는 받는 매장 관리자, 출발 전 배정 취소는 배정 매장 관리자만 처리한다. |
| GET·POST /operations/support-requests | 부매니저 GET은 담당 매장 storeId를 전달한다. POST는 requestingStoreId, sourceStoreId, headcount를 전달한다. |
| POST /operations/support-requests/{id}/decision | approve와 workerIds를 전달한다. 인력을 보내는 매장이 결정한다. 승인 시 정원과 같은 인원, 거절 시 빈 배열을 보낸다. |
| POST /stock-fetch-requests/{id}/depart | 수락자의 창고 출발을 기록한다. |
| POST /stock-fetch-requests/{id}/return | 출발 후 확보량이 0이거나 이동 중 해제된 담당자가 복귀를 기록한다. |
| POST /stock-fetch-requests/{id}/release | 총괄 또는 도착 매장 부매니저가 reason을 남기고 미완료 업무를 해제한다. 응답은 CANCELLED다. |

아래의 기존 지원 API 초안은 위 구현 경로로 대체한다. 현장 업무 간 상태가 충돌하면 409를 반환한다.

**Base URL:** `/api/v1` · **기준일:** 2026-11-05  
[확정] 대화에서 확정한 경로·비즈니스 규칙 / [권장] 구현 편의를 위한 DTO·예외/멱등 상세 / [미결] 정책 결정이 필요한 API는 별도 표시한다.

> 이 문서는 **실제 구현할 계약의 기준**이다. 아직 코드에 모든 API가 존재한다는 뜻이 아니다. 대표 JSON의 ID·시각·매장명은 설명용 가상 값이다.

## 1. 공통 API 규약

### 1.1 인증·권한·시각

- Access JWT: `Authorization: Bearer {accessToken}`. 업무 API는 `User.status=ACTIVE`와 해당 `role`·리소스 매장 범위 확인.
- Refresh Token: HttpOnly, Secure(HTTPS), 적절한 SameSite 쿠키 사용 **[권장]**. 쿠키 기반 Refresh/Logout에는 CSRF·Origin 보호 적용.
- 클라이언트는 `createdBy`, `requestedBy`, `assignedTo`, `recordedAt`, `currentStoreId` 등 **서버가 책임지는 값**을 임의로 입력하지 않는다.
- 요청의 `@AuthenticationPrincipal`에서 본인을 식별하고 DB에서 계정 상태와 매장 범위를 확인한다.
- API 일시각은 offset 있는 ISO 8601. 저장은 UTC, `workDate`와 30분 경계 판단은 `Asia/Seoul`.
- JSON ID는 JavaScript의 큰 정수 정밀도 손실을 방지하기 위해 문자열 응답을 고려할 수 있으나 **MVP 제안**이다. 아래 설명 예제는 읽기 편하게 숫자를 사용하고, 프론트/백엔드 구현 전 하나로 통일한다.

### 1.2 HTTP 및 오류

| 결과 | 상태 | 정책 |
|---|---|---|
| 조회·상태 변경 | 200 OK | 응답 DTO 반환 |
| 생성 | 201 Created | DTO, 가능하면 Location 헤더 |
| 본문 없는 삭제 | 204 No Content | 구독 해제 등 |
| 입력 형식·검증 실패 | 400 Bad Request | Bean Validation/도메인 검증 |
| 로그인 필요·토큰 오류 | 401 Unauthorized | 인증 실패 |
| 권한/매장 범위 거부 | 403 Forbidden | 인증은 되었으나 동작 불가 |
| ID 없음 | 404 Not Found | 해당 리소스 없음 |
| 이미 처리됨/상태 충돌/동시성 경쟁 | 409 Conflict | 상태 전이 불가 |
| 일시적 인프라 장애 | 503 Service Unavailable | 조건에 맞는 한정적 처리 |

```json
{
  "code": "STOCK_FETCH_INVALID_STATE",
  "message": "현재 가져오기 요청 상태에서는 처리할 수 없습니다.",
  "timestamp": "2026-11-05T09:22:00Z",
  "traceId": "example-trace-id",
  "fieldErrors": []
}
```

**Phase 1 구현(2026-11-07):** 공통 오류 DTO는 위의 5개 필드를 사용한다.
`fieldErrors` 항목은 `{ "field": "quantity", "message": "수량은 0 이상이어야 합니다." }`
형식이며 입력 원문/거부된 값은 포함하지 않는다. UTC `Clock`으로 `timestamp`를 생성하고,
서버 MDC의 `traceId`가 없으면 요청 범위 UUID를 생성한다. 클라이언트 추적 헤더는 사용하지 않는다.
처리되지 않은 예외는 `INTERNAL_SERVER_ERROR`/500과 고정 메시지를 반환하며,
로그에는 추적 ID와 예외 클래스만 남긴다. 응답은 Accept 불일치 오류에서도 JSON이다.
MVC의 잘못된 JSON·누락/타입 오류·요청 Bean Validation은 `VALIDATION_FAILED`/400,
없는 경로는 `RESOURCE_NOT_FOUND`/404, 메서드 불일치는 `METHOD_NOT_ALLOWED`/405,
응답 형식 불일치는 `NOT_ACCEPTABLE`/406, 요청 Content-Type 오류는
`UNSUPPORTED_MEDIA_TYPE`/415로 매핑한다. 기타 프레임워크 오류는 원래 HTTP 상태를 보존하면서
4xx는 `REQUEST_FAILED`, 5xx는 `INTERNAL_SERVER_ERROR`(503은 `SERVICE_UNAVAILABLE`)로 반환한다.
Store 및 관리자 가입 심사 API의 Spring Security 필터 401/403은 공통 ApiError 형식으로 구현했다. 나머지 경로의 필터 응답 통합은 인증 구현 단계에서 처리한다.

- 페이지 조회는 기본 `page=0&size=20`, 최대 size=100 **[권장]**. 대량 알림/이력은 `cursor` 기반 페이지네이션을 선택할 수 있으며 실제 각 엔드포인트 계약을 구현 때 고정한다.
- [권장] 생성·완료 명령의 네트워크 재시도는 `Idempotency-Key` 헤더 또는 요청 키 테이블/도메인 유일성으로 통제한다. **키 설계가 확정되지 않았으므로 자동으로 모두 멱등하다고 주장하지 않는다.**
- JWT 만료와 사용자 비활성화 등 계정 상태 검사는 별개다. 토큰이 유효해도 권한이 철회됐으면 업무 API를 거부해야 한다.

### 1.3 역할 기호

- **STAFF+**: ACTIVE STAFF, ASSISTANT_MANAGER, MANAGER가 가진 일반 조회 기능. 명령마다 현재 근무 상태 검증은 별개.
- **AM(매장)**: 그 매장을 자신의 `homeStoreId`로 관리하는 ACTIVE ASSISTANT_MANAGER.
- **MANAGER**: ACTIVE 총괄 매니저. 일반 직원과 동일한 자기 근무 동작에 대해서는 별도 자격 검사.

---

## 2. Auth · User · Store

**구현 상태(2026-11-10):** Store/User 영속성, 공개 회원가입, 초기 관리자 생성, 인가 서비스 및 Store 조회·관리 API를 구현했다. 인증 사용자 계약은 실제 Access JWT 검증으로 연결했다. 승인 대기 목록·승인·거절 API도 구현했다. 로그인·Access JWT·내 정보 조회를 구현했다(2026-11-11). Refresh/로그아웃 및 즉시 Access 차단도 3-2로 구현했다. 나머지 User 관리 API와 현재 근무자 조회는 미구현이다.

### 2.1 엔드포인트

| Method | Endpoint | 권한 | 주요 요청/기능 |
|---|---|---|---|
| POST | `/auth/signup` | 공개 | `{name,email,password}` → PENDING 가입 |
| POST | `/auth/login` | 공개 | `{email,password}` → Access JWT 및 Refresh 세션 |
| POST | `/auth/refresh` | Refresh 쿠키 | Refresh 회전/재발급 |
| POST | `/auth/logout` | 로그인 사용자 | 현재 Refresh 세션 폐기 |
| GET | `/users/me` | ACTIVE | 내 계정/역할/기본 소속 |
| GET | `/admin/users/pending` | MANAGER | 승인 대기 목록 |
| POST | `/admin/users/{id}/approve` | MANAGER | `{role,homeStoreId}` 승인 |
| POST | `/admin/users/{id}/reject` | MANAGER | `{reason?}` 거절 |
| PATCH | `/admin/users/{id}/role` | MANAGER | `{role}` 역할 변경·범위 검증 |
| PATCH | `/admin/users/{id}/home-store` | MANAGER | `{homeStoreId}` 기본 소속 변경 |
| POST | `/admin/users/{id}/deactivate` | MANAGER | 계정 비활성화 [권장] |
| GET | `/stores` | STAFF+ | 매장 목록 |
| GET | `/stores/{id}` | STAFF+ | 매장 상세 |
| POST | `/stores` | MANAGER | `{name,code}` 매장 생성 |
| PATCH | `/stores/{id}` | MANAGER | 이름 등 수정 |
| PATCH | `/stores/{id}/deactivate` | MANAGER | 비활성화 [권장] |
| GET | `/stores/{id}/working-staff` | STAFF+ | 현재 해당 매장에서 WORKING인 직원 목록 |

### 2.2 회원가입 — POST `/auth/signup`

```json
{
  "name": "홍길동",
  "email": "staff@example.com",
  "password": "example-only-password"
}
```

**201 Created**

```json
{
  "id": 101,
  "name": "홍길동",
  "email": "staff@example.com",
  "role": "STAFF",
  "status": "PENDING",
  "homeStoreId": null
}
```

**확정:** 가입 요청에 `role`, `homeStoreId`를 받지 않는다. 계정 승인 권한은 MANAGER에게만 있다. 이메일 정규화, 중복 DB UNIQUE, 비밀번호 안전한 해시가 필요하다.

**구현(Phase 2-2B):**
- 이름은 공백만 입력할 수 없으며 최대 100자다.
- 이메일은 앞뒤 공백 제거·Locale.ROOT 소문자화 후 필수값·형식·최대 254자를 검증한다. 실제 메일 소유 확인은 구현하지 않았다.
- 비밀번호는 공백만 입력할 수 없으며 8~72자, UTF-8 인코딩 시 최대 72바이트다. 앞뒤 공백을 보존하며 문자 종류 조합은 강제하지 않는다.
- `name`, `email`, `password` 이외의 필드는 무시하지 않고 400 `VALIDATION_FAILED`로 거부한다. 잘못된 JSON·입력 검증 실패도 같은 공통 오류 형식이다. 입력 원문은 오류 응답에 포함하지 않는다.
- 사전 이메일 중복 검사와 DB `uk_users_email` UNIQUE 위반을 모두 409 `DUPLICATE_EMAIL`로 처리한다. 다른 DB 제약 오류를 이메일 중복으로 바꾸지 않는다.
- 성공은 201과 위 6개 필드의 DTO만 반환한다. 비밀번호·해시·토큰을 반환하지 않고 로그인 세션도 만들지 않는다. 조회용 사용자 API가 아직 없으므로 Location 헤더는 생략한다.
- 해시는 Spring Security DelegatingPasswordEncoder + BCrypt 비용 12를 사용해 `{bcrypt}` 접두사와 함께 저장한다. Salt는 매번 자동 생성된다.
- 공개 보안 체인은 해당 POST 경로에만 매칭되고 STATELESS이며 해당 체인에서만 CSRF 검사를 제외한다. 계정 승인·거절은 별도 관리자 API로 구현했다. 로그인·Access JWT는 3-1, Refresh·로그아웃은 3-2로 구현했다. 현재 로그인/쿠키 POST의 CSRF·Origin 및 Bearer 인증 계약은 마지막 3-2 절을 따른다.

### 2.3 승인 — POST `/admin/users/{id}/approve`

```json
{
  "role": "ASSISTANT_MANAGER",
  "homeStoreId": 2
}
```

검증: 대상 상태 PENDING, 매장 ACTIVE, STAFF/ASSISTANT_MANAGER는 homeStoreId 필수, MANAGER 부여는 별도 안전한 부트스트랩/권한 부여 정책에 따름. 승인자와 시각을 서버가 기록한다. 동일 승인/거절 경쟁을 DB에서 제어한다.

### 2.4 로그인·Refresh

```json
POST /api/v1/auth/login
{
  "email": "staff@example.com",
  "password": "example-only-password"
}
```

```json
{
  "accessToken": "<signed-jwt>",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "user": {"id": 101, "name": "홍길동", "role": "STAFF", "status": "ACTIVE", "homeStoreId": 2}
}
```

Refresh Token은 HttpOnly/Secure 쿠키에만 제공한다. 2026-11-11 사용자 확정으로 Access 900초, Refresh 최초 로그인부터 604800초, 로그아웃 후 Access 즉시 차단을 적용했다. `AuthSession`에서 Refresh 해시·계열·만료·폐기를 관리하고 회전 경쟁을 테스트한다. PENDING/REJECTED/INACTIVE 상태는 업무 토큰을 발급하지 않는다.

---

## 3. WorkSchedule · Attendance · CheckOutNotice

### 3.1 엔드포인트

| Method | Endpoint | 권한 | 기능 |
|---|---|---|---|
| POST | `/work-schedules` | MANAGER | 근무 일정 생성 |
| GET | `/work-schedules/me` | 본인 | 개인 일정 |
| GET | `/work-schedules` | AM(해당 매장), MANAGER | 매장/날짜별 일정 |
| GET | `/work-schedules/{id}` | 본인, AM(일정 매장), MANAGER | 일정 상세 |
| PATCH | `/work-schedules/{id}` | MANAGER | 일정 출근/예정 퇴근/매장 변경 |
| POST | `/work-schedules/{id}/cancel` | MANAGER | 일정 취소 |
| POST | `/attendances/me/check-in` | 본인 | 일정 기반 실제 체크인 |
| POST | `/attendances/me/check-out` | 본인 | 현재 활성 출근의 실제 체크아웃 |
| GET | `/attendances/me/current` | 본인 | 내 활성 근무·현재 매장 |
| GET | `/attendances/me` | 본인 | 내 출퇴근 이력 |
| GET | `/attendances` | AM(일정 매장), MANAGER | 직원 출퇴근 조회 |
| POST | `/attendances/{id}/approve` | AM(일정 매장) | 30분 단위 운영 기록 입력 및 승인 |
| POST | `/checkout-notices` | AM(일정 매장) | 직원 여러 명에게 퇴근 안내 |
| GET | `/checkout-notices/me` | 본인 | 퇴근 안내 내역 [권장 추가] |
| POST | `/checkout-notices/{id}/acknowledge` | 대상 본인 | 퇴근 안내 확인 |

### 3.2 일정 생성 — POST `/work-schedules`

경기일 예시:

```json
{
  "userId": 101,
  "storeId": 2,
  "startAt": "2026-11-05T10:00:00+09:00",
  "endAt": null
}
```

비경기일 예시:

```json
{
  "userId": 101,
  "storeId": 2,
  "startAt": "2026-11-06T09:00:00+09:00",
  "endAt": "2026-11-06T19:00:00+09:00"
}
```

- [확정] endAt 선택 가능. 존재하면 endAt > startAt.
- [권장] 동일 직원의 서울 시간 기준 `workDate`에 SCHEDULED 일정 하나만 허용. User 행 잠금과 활성 일정 UNIQUE.
- [권장] 이미 체크인한 일정의 startAt/storeId 변경 또는 취소는 409; 실제 발생한 근무 기록 보존.

### 3.3 실제 출퇴근 — POST `/attendances/me/check-in` · `/check-out`

체크인 요청:

```json
{
  "workScheduleId": 701
}
```

체크인 성공 예시:

```json
{
  "id": 801,
  "workScheduleId": 701,
  "checkInAt": "2026-11-05T00:58:00Z",
  "checkOutAt": null,
  "recordedCheckOutAt": null,
  "approvalStatus": "PENDING"
}
```

**체크아웃 요청은 본문 없음.** 서버가 인증된 사용자의 유일한 활성 Attendance를 찾고, 현재 지원 배정 ASSIGNED/ARRIVED/RETURNING 여부를 검사한 다음 `checkOutAt`을 서버 시각으로 기록한다. 클라이언트가 실제 시각을 보내지 않는다. 여러 활성 출근이 조회되면 데이터 이상으로 처리하고 조용히 임의 종료하지 않는다.

체크아웃 응답 예시:

```json
{
  "id": 801,
  "workScheduleId": 701,
  "checkInAt": "2026-11-05T00:58:00Z",
  "checkOutAt": "2026-11-05T09:12:00Z",
  "recordedCheckOutAt": null,
  "approvalStatus": "PENDING"
}
```

- 2026-11-14 확정: 체크아웃 대상 ID를 X-Attendance-Id 헤더로, 요청 키를 Idempotency-Key 헤더로 필수 전달한다. 아래 Phase 5-1 구현 계약이 이 절의 활성 근무 자동 선택/재시도 미결 설명보다 우선한다.
- 근무 일정 소유·ACTIVE 계정·사용자당 활성 근무 하나·상태 전이를 User 단위 잠금/트랜잭션으로 보호한다.

### 3.4 운영 기록 승인 — POST `/attendances/{id}/approve`

```json
{
  "recordedCheckOutAt": "2026-11-05T18:00:00+09:00"
}
```

**200 OK**

```json
{
  "id": 801,
  "checkOutAt": "2026-11-05T09:12:00Z",
  "recordedCheckOutAt": "2026-11-05T09:00:00Z",
  "approvalStatus": "APPROVED",
  "approvedBy": 201,
  "approvedAt": "2026-11-05T09:20:00Z"
}
```

2026-11-18 확정: 원래 WorkSchedule.storeId의 ACTIVE AM만 승인하며 본인 승인도 허용한다. PENDING/30분 단위/허용 시각 범위를 검증한다. 직원 체크아웃은 필수가 아니며 누락 시 원본 checkOutAt=NULL을 보존하고 운영 승인으로 종료한다. 차이 사유는 요구하지 않는다. 상세는 아래 Phase 5-2 계약을 따른다.

### 3.5 퇴근 안내 — POST `/checkout-notices`

```json
{
  "workScheduleIds": [701, 702],
  "plannedCheckOutAt": "2026-11-05T18:30:00+09:00"
}
```

**201 Created**

```json
{
  "notices": [
    {"id": 901, "workScheduleId": 701, "plannedCheckOutAt": "2026-11-05T09:30:00Z", "acknowledgedAt": null},
    {"id": 902, "workScheduleId": 702, "plannedCheckOutAt": "2026-11-05T09:30:00Z", "acknowledgedAt": null}
  ]
}
```

모든 대상이 해당 AM의 관리 매장에 속하는지 확인하고 한 트랜잭션에서 생성한다. 재공지 시 **새 Notice 행**을 생성한다. `POST /checkout-notices/{id}/acknowledge`는 본인 안내에 대해서만 서버 확인 시각을 기록하고 이미 확인했다면 최초 시각 유지. `WorkSchedule.endAt`과 `Attendance.checkOutAt`은 변경하지 않는다.

---

## 4. Product · ProductVariant · StorageLocation · StockRecord

### 4.1 엔드포인트

| Method | Endpoint | 권한 | 기능 |
|---|---|---|---|
| GET | `/products?keyword=&page=0&size=20` | STAFF+ | 상품/옵션 검색 |
| GET | `/products/{id}` | STAFF+ | 상품·옵션 목록 |
| GET | `/product-variants/{id}` | STAFF+ | 옵션 상세(Redis 최근 조회 기록은 후속) |
| GET | `/product-variants/{id}/stock-records` | STAFF+ | 위치별 마지막 확인값 |
| GET | `/products/recent` | 본인 | Redis 최근 조회한 옵션 10개 |
| POST | `/products` | MANAGER | 상품·첫 옵션 동시 등록 |
| PATCH | `/products/{id}` | MANAGER | 공통 상품 수정 |
| POST | `/products/{id}/variants` | MANAGER | 상품 옵션 등록 |
| PATCH | `/product-variants/{id}` | MANAGER | 옵션 수정 |
| GET | `/storage-locations` | STAFF+ | 내부/공용 위치 조회 |
| GET | `/storage-locations/{id}` | STAFF+ | 위치 상세 |
| POST | `/storage-locations` | MANAGER | 창고/위치 등록 |
| PATCH | `/storage-locations/{id}` | MANAGER | 이름/활성 상태 변경 |
| GET | `/stock-verifications` | STAFF+ 범위 검사 | 마지막 확인 이력 검색 [권장] |

### 4.2 상품·옵션 구현 계약 (2026-11-20)

아래 카탈로그 API는 구현됐다. 위치 API는 아래 4.2.1에 구현 계약을 명시한다. 재고·Redis 최근 조회 API는 후속이며, 옵션 상세 조회는 현재 Redis 기록을 생성하지 않는다. 모든 경로는 `/api/v1` 접두사를 사용하고 Access Bearer로 인증한다. 카탈로그는 전 매장 공통이므로 담당 매장 필터가 없다.

| Method | Endpoint | 권한 | 응답 |
|---|---|---|---|
| POST | `/products` | ACTIVE MANAGER | 상품과 첫 옵션을 함께 생성, 201 |
| PATCH | `/products/{id}` | ACTIVE MANAGER | 상품 수정, 200 |
| GET | `/products` | ACTIVE STAFF+ | 상품 요약 페이지 |
| GET | `/products/{id}` | ACTIVE STAFF+ | 상품 정보와 옵션 페이지 |
| POST | `/products/{id}/variants` | ACTIVE MANAGER | 옵션 추가, 201 |
| GET | `/products/{id}/variants` | ACTIVE STAFF+ | 옵션 페이지 |
| GET | `/product-variants/{id}` | ACTIVE STAFF+ | 옵션 상세 |
| PATCH | `/product-variants/{id}` | ACTIVE MANAGER | 옵션 수정, 200 |

**상품과 첫 옵션 생성**

```json
{
  "name": "부채",
  "category": "응원용품",
  "description": null,
  "firstVariant": {"sku": "FAN-001", "size": null, "color": null}
}
```

- `firstVariant`와 SKU는 필수다. 상품·첫 옵션은 한 트랜잭션이며 첫 옵션 저장이 실패하면 상품도 남지 않는다.
- 응답은 `{product:{id,name,category,description,active,createdAt,updatedAt}, firstVariant:{id,productId,productName,sku,size,color,active,effectiveActive,createdAt,updatedAt}}`다. Location은 상품 상세 경로다.
- 색상·사이즈가 없는 상품도 SKU를 가진 옵션 1개를 생성한다. 두 속성은 독립적으로 선택이며 미지정·빈 문자열은 null로 저장한다. 임의의 `없음`, `FREE` 값을 자동 생성하지 않는다.
- 상품명 200자 필수, 분류 100자 선택, 설명 10,000자 선택. SKU 100자 필수, 사이즈 50자·색상 80자 선택. 앞뒤 공백은 strip한다. SKU는 Locale.ROOT 대문자로 정규화한 후 길이를 검사한다.
- SKU는 전 카탈로그에서 고유하며 비활성 SKU도 재사용할 수 없다. SKU·상위 상품은 생성 후 변경 불가다. DB UNIQUE도 동시 중복을 방지하고 중복은 `DUPLICATE_SKU` 409다. 같은 사이즈·색상의 별도 SKU 생성은 허용한다.

**수정 및 활성 상태**

- 상품 PATCH 본문은 `{name,category,description,active}`, 옵션 PATCH는 `{size,color,active}`다. 수정 가능한 필드 묶음을 교체한다. name/active 필수이며 생략한 선택 문자열은 null로 초기화한다. 허용하지 않은 필드는 400이다.
- 새 상품·옵션은 활성으로 생성한다. 상품 비활성화 시 자식 옵션의 active 값을 덮어쓰지 않는다. `effectiveActive = product.active && variant.active`로 사용 가능 여부를 응답한다. 재활성화하면 자식의 기존 설정이 복원된다.
- 비활성 상품에 옵션 추가는 `PRODUCT_INACTIVE` 409다. 기존 옵션의 속성·active 수정은 가능하다. 삭제 API는 제공하지 않는다.
- 변경은 상품 행을 `PESSIMISTIC_WRITE`로 잠근다. 옵션 수정은 불변 부모 ID만 먼저 읽고 **Product → ProductVariant** 순서로 잠근다. 상품 비활성화와 옵션 추가가 동시에 진행될 때 같은 부모 행에서 직렬화한다.

**조회·검색·페이지**

- 일반 조회는 활성 상품·옵션만 노출한다. 비활성 상세는 404다. `includeInactive=true`는 ACTIVE MANAGER만 사용하며 자식 비활성 설정도 반환한다. MANAGER도 기본값은 false다.
- 상품 목록: `keyword` 선택(최대200자), `page=0`, `size=20`(1~100), id ASC 고정. 상품명 또는 옵션의 SKU·사이즈·색상 부분 일치로 상품을 검색한다. 이름·속성은 대소문자를 구분하지 않고 SKU는 대문자 정규화한다. `%`, `_`, `!`는 검색 와일드카드가 아닌 문자로 처리한다. 카테고리·설명은 검색 대상이 아니다.
- 기본 검색의 옵션 조건은 활성 옵션만 검사한다. 상품명 자체가 일치하면 활성 옵션 수가 0개여도 활성 상품은 조회된다. 동일 상품에 여러 옵션이 일치해도 상품은 한 번만 나온다.
- 목록 응답: `{content:[{id,name,category,active}],page,size,totalElements,totalPages}`. 설명과 전체 옵션은 중첩하지 않는다.
- 상품 상세 응답: `{product:{...}, variants:{content:[옵션상세],page,size,totalElements,totalPages}}`. `variantPage=0`, `variantSize=20`(최대100)이며 옵션 id ASC다.
- 별도 옵션 목록은 `page=0`, `size=20`(최대100), id ASC다. 옵션 상세에는 옵션 자체 active와 부모까지 반영한 effectiveActive를 모두 포함한다.
- 시각은 UTC ISO 8601이며 DB는 UTC DATETIME(6)이다. 페이지 번호 음수·크기 범위 초과·offset 정수 범위 초과는 400이다.
- 부분 일치 검색은 일반 MySQL 쿼리로 처리한다. 대규모 검색을 위한 전문 검색과 Redis 기록은 후속 범위다.

### 4.2.1 보관 위치 관리 구현 계약 (2026-11-20)

Access Bearer 전용이며 등록·수정은 ACTIVE MANAGER, 일반 조회는 ACTIVE 직원 전체가 가능하다. 다른 매장 위치도 조회할 수 있다. 재고 업무 수락 권한과 조회 권한은 별개다.

| Method | Endpoint | 동작 |
|---|---|---|
| POST | `/storage-locations` | 위치 생성, 201 및 Location 헤더 |
| PATCH | `/storage-locations/{id}` | 이름·active 묶음 수정, 200 |
| GET | `/storage-locations` | 필터·페이지 조회 |
| GET | `/storage-locations/{id}` | 단건 조회 |

내부 위치 생성:

```json
{"name":"매장 내부창고","type":"INTERNAL","storeId":1}
```

공용 위치 생성:

```json
{"name":"공용 보관실","type":"SHARED_EXTERNAL","storeId":null}
```

- 이름은 strip 후 필수 1~120자. INTERNAL은 존재하는 활성 매장 ID 필수, SHARED_EXTERNAL은 매장 지정 금지다. 생성 시 active=true.
- 공용 외부창고·143은 V11에서 각각 한 행으로 생성한다. 각 매장마다 별도로 생성하지 않는다. 같은 매장 내부/공용 범위 내 동일 이름은 비활성 행도 포함해 409 `DUPLICATE_STORAGE_LOCATION`이다. 다른 매장은 동일 이름 허용. 이름 비교는 DB 기본 collation을 따른다.
- PATCH 본문은 `{name,active}` 두 값 필수다. type/storeId/parentId 등 허용하지 않은 필드는 400이다. 유형·소속 매장은 생성 후 변경할 수 없다. 계층 구조·삭제 API는 없다.
- 비활성 매장 내부 위치의 등록과 active=true 수정은 409 `STORAGE_LOCATION_STORE_INACTIVE`다. active=false 수정은 이름 변경과 함께 허용한다.
- 내부 위치 등록은 매장 행을 잠근 후 검증한다. 수정은 불변 소속 ID만 먼저 조회하고 Store → StorageLocation 순서로 잠근다. 공용 수정은 위치만 잠근다. DB UNIQUE 위반도 409로 변환하며 실패한 수정 전체를 롤백한다.
- 목록: `type` 선택, `storeId` 선택, `includeInactive=false`, `page=0`, `size=20`(1~100), id ASC. 필터는 AND이며 storeId는 정확히 일치하는 내부 위치만 반환한다. 공용 위치를 자동으로 합치지 않는다. 없는 매장 ID나 SHARED_EXTERNAL+storeId 조합은 빈 페이지다. 0 이하 매장 ID·잘못된 enum/페이지는 400이다.
- 기본 목록/상세는 위치 자체 active=true만 반환한다. 매장 active를 자동 적용하거나 위치 상태를 일괄 변경하지 않는다. 향후 재고 명령에서 매장 자격을 재검증한다.
- `includeInactive=true`는 MANAGER만 허용한다. 기본 단건 조회에서 비활성 위치는 404 `STORAGE_LOCATION_NOT_FOUND`다.
- 응답: `{id,name,type,storeId,active,createdAt,updatedAt}`. 목록은 `{content:[...],page,size,totalElements,totalPages}`. 시각은 UTC ISO 8601이며 DB DATETIME(6)로 저장한다.

### 4.3 위치별 마지막 수동 확인값 — GET `/product-variants/{id}/stock-records`

```json
{
  "productVariantId": 1002,
  "locations": [
    {"storageLocationId": 1, "name": "치어샵 내부창고", "type": "INTERNAL", "storeId": 1, "lastVerifiedQuantity": 8, "lastVerifiedAt": "2026-11-03T05:20:00Z"},
    {"storageLocationId": 3, "name": "외부창고", "type": "SHARED_EXTERNAL", "storeId": null, "lastVerifiedQuantity": 25, "lastVerifiedAt": "2026-11-01T02:30:00Z"},
    {"storageLocationId": 4, "name": "143", "type": "SHARED_EXTERNAL", "storeId": null, "lastVerifiedQuantity": null, "lastVerifiedAt": null}
  ]
}
```

- `null`은 미확인, `0`은 사람이 확인한 0개.
- 공용 외부 창고를 여러 매장의 별도 수량으로 표시하거나, 서로 다른 시점에 확인한 값을 **실시간 총재고로 단정**하지 않는다.
- `StockRecord`에는 직접 수량 변경 API를 두지 않는다. `StockVerification`을 거쳐 갱신한다.
- 활성 위치에 레코드가 전혀 없는 경우도 UI가 미확인으로 볼 수 있도록 null DTO 합성 [권장].

**구현(2026-12-10):** ACTIVE 계정의 공통 조회로, 근무 중 여부·소속 매장으로 조회를 제한하지 않는다. 부모 상품과 옵션이 모두 활성이어야 하며 없거나 비활성이면 404 PRODUCT_VARIANT_NOT_FOUND다. 0 이하 ID는 400이다. 응답은 `{productVariantId,locations:[...]}`이며 각 위치에 `storageLocationId,name,type,storeId,lastVerifiedQuantity,lastVerifiedAt,lastVerifiedBy`를 제공한다. 활성 위치 전체를 위치 id ASC로 한 번씩 반환하고 위치가 없으면 빈 배열이다. 페이지·storeId 필터·includeInactive 옵션은 이번 범위에 없다. 활성 기준은 기존 보관 위치 API와 같은 위치 자체 active이며 소속 매장 비활성화를 자동 전파하지 않는다. LEFT JOIN으로 레코드 미생성 위치의 확인 필드를 모두 null로 합성하며 조회는 쓰기를 수행하지 않는다. 시각은 UTC ISO 8601이다. V13에서 공용 창고 가져오기 및 직접 확인 API를 추가했으며 5절을 따른다.

### 4.4 최근 조회 — GET `/products/recent`

직원이 `GET /product-variants/{id}`로 **실제 상세 조회에 성공한 옵션 ID**를 Redis LIST 앞에 이동한다. 같은 ID의 기존 항목 제거 → LPUSH → LTRIM 10개 → TTL 7일. 가능한 경우 원자적으로 실행한다. Redis 오류면 상품 상세 조회는 정상 200으로 마친다. 최근 목록 조회는 자체적으로 조회 기록을 갱신하지 않는다.

---

## 5. 상품 가져오기 요청 생성·조회·수락 및 가져오기 완료·이력 저장

2026-12-10 확정: 기존 단순 재고 확인 요청 설계를 공용 창고 가져오기로 변경한다. INTERNAL 출발 요청과 매장 간 이동, 수령자 확인 API는 제공하지 않는다. 완료자는 수락자 본인이다.

| Method | 경로(`/api/v1`) | 권한/기능 |
|---|---|---|
| POST | `/stock-fetch-requests` | 현재 WORKING 직원의 공용 창고 가져오기 요청 |
| GET | `/stock-fetch-requests?storeId=...&page=0&size=20` | 해당 매장 현재 근무자/담당 부매니저/MANAGER의 전체 상태 이력 |
| GET | `/stock-fetch-requests/me?page=0&size=20` | ACTIVE 본인이 생성한 요청 이력(퇴근 후에도 조회) |
| GET | `/stock-fetch-requests/{id}` | 요청자·수락자 또는 위 매장 조회 권한자 |
| POST | `/stock-fetch-requests/{id}/accept` | 도착 매장 현재 WORKING 직원 한 명 수락 |
| POST | `/stock-fetch-requests/{id}/pickup` | 수락자 본인이 확보 수량·창고 잔여 확인값 기록 후 출발 |
| POST | `/stock-fetch-requests/{id}/complete` | 수락자 본인이 전달 완료 처리, 본문 없음 |
| POST | `/stock-verifications` | 현재 WORKING 직원의 직접 수량 확인·이력 저장 |

Bearer 전용이다. 본문의 actor/store/time 위조 필드는 400이다. page>=0, size1~100, id DESC이며 목록은 `{content,page,size,totalElements,totalPages}`다. 역할만으로 수락·완료 명령을 우회하지 않는다.

### 5.1 가져오기 요청 생성

```json
{"productVariantId":1002,"storageLocationId":4,"requestedQuantity":5}
```

201 응답은 요청 DTO다. 요청자와 destinationStoreId는 서버가 현재 근무 상태로 정한다. 활성 상품/옵션·활성 SHARED_EXTERNAL 위치·활성 현재 매장을 검증한다. 내부 위치는 400 STOCK_FETCH_SHARED_ONLY다. 마지막 확인값이 없거나 부족해도 요청을 허용하며 재고를 예약/차감하지 않는다. 생성 재시도 멱등 키와 우선순위·취소·재배정은 이번 범위에 없다.

### 5.2 조회·단독 수락

수락은 User 잠금 및 현재 근무 잠금 읽기 → Request FOR UPDATE → 현재 근무 매장·활성 마스터 검사 → REQUESTED에서 ACCEPTED 전이로 처리한다. 서로 다른 직원의 동시 수락은 한 명만 성공하고 나머지는 409 STOCK_FETCH_INVALID_STATE다. 같은 수락자가 ACCEPTED에서 재전송하면 원래 수락 시각을 유지한다. 다른 매장은 403 STORE_ACCESS_DENIED, 미근무는 409 WORKING_REQUIRED다.

### 5.3 확보 후 출발 및 수량 확인 이력

```json
{"actualQuantity":3,"remainingQuantity":7,"note":"창고 잔여 수량 직접 확인"}
```

actualQuantity는 0~requestedQuantity, remainingQuantity는 직접 확인한 창고 잔여 수량>=0이다. 1개 이상 확보하면 IN_TRANSIT, 0개면 UNAVAILABLE로 즉시 종료한다. 확보 본인 이외에는 403 STOCK_FETCH_NOT_ASSIGNED다.

한 트랜잭션에서 요청의 실제 수량/상태/출발 시각, StockVerification(창고 잔여 수량), StockRecord의 수량/확인자/시각을 저장한다. 요청별 확인 이력 FK는 UNIQUE다. 같은 수락자의 동일 본문 재전송은 이력·최신값을 다시 쓰지 않는다. 이후 다른 직원이 더 최근 수량을 기록한 상태도 재전송으로 덮어쓰지 않는다. 다른 내용 재전송은 409다.

### 5.4 가져오기 완료 및 이력 저장

IN_TRANSIT에서 수락한 직원 본인만 COMPLETED로 전이할 수 있다. 요청자·같은 매장 다른 직원·총괄은 대신 완료할 수 없다. 현재 도착 매장 WORKING을 검사하며 수락자는 완료까지 근무 종료할 수 없다. 일부 전달도 그 요청을 종료하고 부족분을 별도 남기지 않는다.

완료 시 completedAt을 저장한다. 요청·실제 수량·담당자·생성/수락/출발/완료 시각·메모는 요청 행에 보존하며 GET 목록/상세에서 이력을 조회한다. 완료 재전송은 최초 completedAt을 보존한다. 공용 재고 재차감·도착 매장 재고 자동 가산은 하지 않는다. 이미 COMPLETED인 본인 재전송은 퇴근 후에도 같은 완료 결과를 반환한다.

응답 DTO 필드: `id,productVariantId,storageLocationId,requestedBy,destinationStoreId,requestedQuantity,actualQuantity,remainingQuantity,assignedTo,status,note,requestedAt,acceptedAt,departedAt,completedAt`. 실제 수량과 관련 시각은 확보 전 null이며 모든 시각은 UTC다.

### 5.5 직접 마지막 확인값 갱신

```json
{"productVariantId":1002,"storageLocationId":4,"verifiedQuantity":12,"note":"직접 확인"}
```

201 응답: `{id,stockFetchRequestId:null,productVariantId,storageLocationId,verifiedQuantity,verifiedBy,verifiedAt,note}`. 실제 수량만 입력하고 확인 시각과 확인자는 서버가 기록한다. 현재 근무 매장 내부 위치 또는 공용 위치만 허용하며 상품/옵션/위치/현재 매장 활성 검사를 한다. 이력 생성과 마지막값 갱신은 원자적이다. 요청 없는 직접 확인을 반복하면 새로운 관찰 이력이 남는다. 조회는 기존 GET `/product-variants/{id}/stock-records`를 사용한다.

### 5.6 근무 종료 제한 및 후속 범위

수락자의 ACCEPTED/IN_TRANSIT 업무가 하나라도 있으면 실제 체크아웃과 직원 입력 없는 운영 승인 종료는 409 STOCK_FETCH_UNFINISHED다. User 잠금과 최신 잠금 읽기로 수락·근무 종료의 경합을 제어한다. 이미 종료된 출퇴근의 과거 승인/기존 멱등 응답은 유지한다.

상품·위치 비활성화 후에도 기존 수락자가 업무를 마칠 수 있다. 인력 지원 이동 연계, 알림함·푸시·SSE, 미수락 에스컬레이션과 프론트는 후속이며 이번 API가 전송까지 구현했다는 의미는 아니다.

---

## 6. SupportRequest · StaffAssignment

### 6.1 엔드포인트

| Method | Endpoint | 권한 | 기능 |
|---|---|---|---|
| POST | `/support-requests` | 지원받는 매장 AM | 지원 요청 생성 |
| GET | `/support-requests` | 양측 매장 AM·관련 직원·MANAGER | 관계 범위 내 목록 |
| GET | `/support-requests/{id}` | 양측 관계자 | 요청/배정 상세 |
| POST | `/support-requests/{id}/approve` | 직원 보내는 매장 AM | 요청 승인 |
| POST | `/support-requests/{id}/reject` | 직원 보내는 매장 AM | 요청 거절 |
| POST | `/support-requests/{id}/assignments` | 직원 보내는 매장 AM | 여러 직원 배정 |
| POST | `/support-requests/{id}/cancel` | [미결] | 미진행 요청 취소 |
| POST | `/staff-assignments/{id}/arrival` | 배정 직원 본인 | 지원 매장 도착 확인 |
| POST | `/staff-assignments/{id}/return-start` | 지원받는 매장 AM | 지원 종료·복귀 지시 |
| POST | `/staff-assignments/{id}/return-confirm` | 배정 직원 본인 | 원 매장 복귀 확인 |
| POST | `/staff-assignments/{id}/cancel` | [미결] | 도착 전 배정 취소 |
| GET | `/staff-assignments/me` | 본인 | 본인 지원 이력/상태 |

### 6.2 지원 요청 — POST `/support-requests`

```json
{
  "targetStoreId": 2,
  "requestedCount": 2,
  "reason": "경기 시작 전 고객 증가로 추가 인력 필요"
}
```

```json
{
  "id": 5001,
  "requestingStoreId": 1,
  "targetStoreId": 2,
  "requestedCount": 2,
  "status": "REQUESTED",
  "requestedAt": "2026-11-05T07:30:00Z"
}
```

`requestingStoreId`와 `requestedBy`는 현재 호출자(AM)의 기본 관리 매장을 서버가 결정한다. 이 요청을 받은 매장의 여러 부매니저에게 알림을 생성한다.

### 6.3 승인·거절 경쟁

```sql
UPDATE support_requests
SET status = 'APPROVED',
    responded_by = :managerId,
    responded_at = CURRENT_TIMESTAMP(6)
WHERE id = :requestId
  AND status = 'REQUESTED';
```

승인/거절이 동시에 실행되어도 **한 명만 상태 변경 성공**. 응답자 `homeStoreId==targetStoreId` 검증이 필수. 승인 200, 이미 응답한 요청은 409. 거절은 `{reason}`을 받고 `REJECTED`로 상태를 변경한다.

### 6.4 다중 직원 배정 — POST `/support-requests/{id}/assignments`

```json
{
  "userIds": [103, 104]
}
```

```json
{
  "supportRequestId": 5001,
  "requestStatus": "IN_PROGRESS",
  "assignments": [
    {"id": 7001, "userId": 103, "fromStoreId": 2, "toStoreId": 1, "status": "ASSIGNED"},
    {"id": 7002, "userId": 104, "fromStoreId": 2, "toStoreId": 1, "status": "ASSIGNED"}
  ]
}
```

검증: ① 요청 APPROVED/IN_PROGRESS ② 호출자 AM(targetStoreId) ③ userIds 중복 없음 ④ 요청 인원 초과 없음 ⑤ 모든 대상 직원 ACTIVE, targetStore WORKING, 활성 Attendance 존재 ⑥ 동일 직원 활성 다른 StaffAssignment 없음 ⑦ 전원 검증 성공 시 일괄 INSERT.

**동시성:** SupportRequest 행 잠금으로 배정 정원 보호 + User 행을 ID 오름차순으로 잠금해 직원별 중복 활성 배정 방지. `UNIQUE(support_request_id,user_id)`만으로 서로 다른 요청에 같은 직원 배정되는 문제를 해결할 수 없다. 직원 체크아웃·재고 요청 수락·지원 이동과 동일한 잠금/자격 갱신 규칙을 공유한다.

### 6.5 도착·지원 종료·복귀

| API | 상태 전이 | 처리 주체 | 변경 결과 |
|---|---|---|---|
| `POST /staff-assignments/{id}/arrival` | ASSIGNED→ARRIVED | 배정 직원 | arrivedAt=서버 시각, 현재 매장=toStore |
| `POST /staff-assignments/{id}/return-start` | ARRIVED→RETURNING | 지원받는 매장 AM | returnStartedAt/by 기록, 현재 매장=null |
| `POST /staff-assignments/{id}/return-confirm` | RETURNING→RETURNED | 배정 직원 | returnedAt 기록, 현재 매장=fromStore |

직원이 도착·복귀 확인을 누른 기록이며 GPS로 실제 도착을 검증하는 것은 아니다. REQUEST의 COMPLETED 전이는 필요한 배정 전원이 정상 복귀한 후 수행. **일부 충원 상태의 조기 종료는 [미결]**.

### 6.6 직원의 현재 근무 매장

`GET /stores/{id}/working-staff`의 조회는 `CurrentWorkStatusService` 공통 계산을 사용한다. `ASSIGNED`와 `RETURNING` 중에는 양쪽 매장에서 제외. 같은 정책으로 재고 확인 알림 수신자도 결정한다.

---

## 7. Notification · PushSubscription · SSE

### 7.1 엔드포인트

| Method | Endpoint | 권한 | 기능 |
|---|---|---|---|
| GET | `/notifications` | 본인 | 알림 목록(커서/페이지) |
| GET | `/notifications/unread-count` | 본인 | 미읽음 개수 |
| PATCH | `/notifications/{id}/read` | 수신자 | 개별 읽음 |
| PATCH | `/notifications/read-all` | 본인 | 기존 알림 전체 읽음 |
| GET | `/notifications/stream` | 본인 | SSE 실시간 변경 통지 |
| GET | `/push-subscriptions/vapid-public-key` | ACTIVE | 클라이언트용 VAPID 공개키 [권장 추가] |
| POST | `/push-subscriptions` | ACTIVE | 브라우저 푸시 구독 등록 |
| DELETE | `/push-subscriptions/{id}` | 본인 | 구독 해제/비활성화 |

### 7.2 알림 목록

```json
{
  "content": [
    {
      "id": 9001,
      "type": "STOCK_FETCH_REQUESTED",
      "title": "새 상품 가져오기 요청",
      "body": "143 창고의 홈 유니폼 L을 확인해 주세요.",
      "targetType": "STOCK_FETCH_REQUEST",
      "targetId": 3001,
      "readAt": null,
      "createdAt": "2026-11-05T07:30:00Z"
    }
  ],
  "nextCursor": null,
  "hasNext": false
}
```

`GET /notifications/unread-count`는 `{ "unreadCount": 4 }`를 반환한다. 알림 읽음은 업무 수락·승인/완료와 별개. 개인 읽음 처리 SQL은 `WHERE id=:id AND recipient_id=:me AND read_at IS NULL`로 최초 시각을 보존하고, 0행이면 존재·소유 여부를 확인해 반환한다.

### 7.3 Push 구독 등록

```json
{
  "endpoint": "https://push.example.com/sub/example",
  "keys": {"p256dh": "EXAMPLE_PUBLIC_KEY", "auth": "EXAMPLE_AUTH_KEY"}
}
```

- `userId`는 요청 본문에서 받지 않는다. 인증 사용자에게 연결한다.
- 동일 사용자·동일 endpoint 재등록 시 기존 구독 갱신 [권장]; 다른 사용자 소유 endpoint는 자동 이전 금지.
- 서버는 endpoint/키 원문을 로그·일반 응답에 반환하지 않는다.
- 로그아웃 시 해당 기기 구독을 어떻게 해제할지는 초기 보안 정책과 함께 일관되게 정한다.
- DELETE는 본인 구독만 해제하며 성공 시 204.

### 7.4 SSE — GET `/notifications/stream`

```text
id: 9001
event: notification-created
data: {"notificationId":9001,"type":"STOCK_FETCH_REQUESTED"}

```

- 서버는 **변경 사실과 ID만** 보내고, 브라우저는 REST로 실제 알림/업무 최신 상태 재조회.
- `EventSource` 기본 API는 Authorization 요청 헤더 추가가 어려우므로, Access JWT 헤더를 사용하는 **fetch 기반 SSE 클라이언트** 또는 검증된 별도 인증 설계를 선택.
- URL 쿼리 파라미터에 Access Token을 넣지 않는다.
- 재연결 후 알림함/대기 업무를 반드시 새로 조회한다. SSE는 영구 큐가 아니다.
- PWA Web Push는 Service Worker 구독/권한이 필요하고 iOS 일부 환경에서는 홈 화면 설치 등의 지원 제약이 있으므로 푸시가 없어도 업무는 동작해야 한다.

### 7.5 Delivery Worker (내부 서비스, 공개 API 없음)

1. 업무 커밋 안에서 Notification + 활성 PushSubscription별 NotificationDelivery(PENDING) 생성.
2. 별도 스케줄러가 `status=PENDING`과 `nextAttemptAt<=now`를 대상으로 짧은 DB 트랜잭션에서 PROCESSING 선점, `lockedUntil`·`claimToken` 기록.
3. 잠금 해제 후 외부 Web Push 서비스 호출. 성공 시 `SENT`(제공자 수락)를 기록.
4. 타임아웃·5xx 등 일시 오류는 재시도 예약, 404/410 무효 endpoint는 구독 비활성화 [권장].
5. 재시도 기준안: 실패 후 10초/30초/120초, 총 4회. 실제 운영 상황에 따라 조정.
6. `claimToken`이 더 이상 일치하지 않는 오래된 Worker는 새 Worker의 처리 결과를 덮어쓰지 못한다. 전송 중단/복구 후 **중복 발송 가능성은 남는다**.

---

## 8. 공통 주요 오류 코드

| 코드 | HTTP | 예시 |
|---|---|---|
| `VALIDATION_FAILED` | 400 | 잘못된 시각·이메일·수량 |
| `DUPLICATE_EMAIL` | 409 | 중복 가입 이메일 |
| `UNAUTHENTICATED` / `TOKEN_EXPIRED` | 401 | 유효하지 않은 Access 토큰 |
| `ACCOUNT_PENDING` / `ACCOUNT_REJECTED` / `ACCOUNT_INACTIVE` | 403 | 계정 상태 제한 |
| `STORE_ACCESS_DENIED` | 403 | 소속 매장이 아닌 부매니저의 승인 시도 |
| `USER_NOT_FOUND` / `STORE_NOT_FOUND` | 404 | 사용자·매장 없음 |
| `WORK_SCHEDULE_NOT_FOUND` / `WORK_SCHEDULE_CONFLICT` | 404 / 409 | 일정 없음 / 중복 날짜 |
| `ALREADY_CHECKED_IN` / `ALREADY_CHECKED_OUT` | 409 | 출퇴근 상태 충돌 |
| `ATTENDANCE_ACTIVE_SUPPORT` | 409 | 지원 중 체크아웃 |
| `ATTENDANCE_NOT_CHECKED_OUT` | 409 | 체크아웃 이전 승인 |
| `ATTENDANCE_ALREADY_APPROVED` | 409 | 승인 후 임의 변경 |
| `INVALID_CHECKOUT_TIME_UNIT` | 400 | 18:15 등 30분 단위 아님 |
| `PRODUCT_NOT_FOUND` / `PRODUCT_VARIANT_NOT_FOUND` | 404 | 상품/옵션 없음 |
| `STORAGE_LOCATION_NOT_FOUND` | 404 | 위치 없음 |
| `STOCK_FETCH_NOT_FOUND` | 404 | 상품 가져오기 요청 없음 |
| `STOCK_FETCH_INVALID_STATE` | 409 | 이미 수락/종료되었거나 다른 확보 내용으로 재전송 |
| `STOCK_FETCH_NOT_ASSIGNED` | 403 | 수락자 본인만 확보/완료 가능 |
| `STOCK_FETCH_SHARED_ONLY` | 400 | 공용 창고 출발 요청만 허용 |
| `STOCK_FETCH_UNFINISHED` | 409 | 미완료 가져오기 배정으로 근무 종료 불가 |
| `WORKING_REQUIRED` | 409 | 현재 근무 중이어야 하는 명령 |
| `INVALID_VERIFIED_QUANTITY` | 400 | 수량 음수 |
| `STOCK_VERIFICATION_CONFLICT` | 409 | 완료 결과 중복·최신값 갱신 충돌 |
| `SUPPORT_REQUEST_NOT_FOUND` | 404 | 지원 요청 없음 |
| `SUPPORT_REQUEST_ALREADY_RESPONDED` | 409 | 승인/거절 이미 처리됨 |
| `SUPPORT_REQUEST_CAPACITY_EXCEEDED` | 409 | 배정 정원 초과 |
| `SUPPORT_ASSIGNMENT_DUPLICATED` | 409 | 직원 활성 중복 배정 |
| `SUPPORT_ASSIGNMENT_INVALID_STATUS` | 409 | 잘못된 배정 상태 전이 |
| `SUPPORT_ASSIGNMENT_NOT_OWNED` | 403 | 직원 본인이 아닌 이동 확인 |
| `NOTIFICATION_NOT_FOUND` | 404 | 알림 없음 |
| `NOTIFICATION_ACCESS_DENIED` | 403 | 타인의 알림 |
| `PUSH_SUBSCRIPTION_CONFLICT` | 409 | 다른 계정의 브라우저 구독 |
| `NOTIFICATION_STREAM_UNAVAILABLE` | 503 | SSE 제공 불가 |

오류 코드 이름은 코드 구현 전에 `ErrorCode` enum과 1:1로 통일한다. **403/404 정보 노출 정책**도 API 전반에서 일관되게 적용한다.

## 9. API 통합 테스트의 핵심 시나리오

| 시나리오 | 테스트 기대값 |
|---|---|
| 가입 요청에 role/homeStoreId 전송 | 무시/거절, 사용자 임의 권한 상승 불가 |
| 경기일 `endAt=null`, 비경기일 `endAt=19:00` | 양쪽 정상 생성 |
| 같은 직원 같은 근무일 동시 일정 생성 | 하나만 성공, 하나 409 |
| 직원 실제 18:12 체크아웃/운영 18:00 승인 | 원본과 운영 시각 모두 유지 |
| 이미 지원 매장으로 이동 중인 직원 체크아웃 | 409 |
| 공용 143 창고 요청 | 요청자 현재 근무 매장을 destinationStoreId로 저장 |
| 같은 재고 요청을 직원 20명이 동시에 수락 | 정확히 1명 성공 |
| 서로 다른 지원 요청에 같은 직원 동시 배정 | 활성 배정 1개만 남음 |
| 요청 정원 1명인데 부매니저 둘이 동시 배정 | 정원 1명 준수 |
| 가져오기 출발 중 StockRecord 갱신 예외 | 요청/확인 이력/최신값 전체 롤백 |
| Redis 다운 중 상품 조회 | 상품 조회 200, 최근 조회는 유예 |
| 푸시 서버 다운 중 재고 완료 | 업무 커밋 완료, Delivery 재시도 |
| 알림 타인 접근/매장 범위 우회 | 403/404 정책대로 거부 |

**구현 후 업데이트할 항목:** 실제 요청 DTO 필드와 Bean Validation, 생성 API의 재시도 키 정책, 목록 페이지/커서 기준, 취소·예외 업무 API, Springdoc(OpenAPI) 경로 검증 결과. 세부 미결은 [06-decisions.md](06-decisions.md)에 유지한다.


## 초기 관리자 생성 및 인가 구현 메모 (2026-11-10)

초기 MANAGER 생성은 HTTP API가 아니다. README의 환경변수 기반 비웹 절차에서 한 번만 수행하며 기존 가입자를 승격하지 않는다. V3 잠금/완료 기록과 사용자 생성을 한 트랜잭션으로 처리한다. 이후 관리자 추가·승인은 별도 정책/후속 작업이다.
UserAuthorizationService는 ACTIVE 확인, 총괄 전용 명령, 담당 매장 부매니저 전용 명령을 각각 검증한다. null/없는 인증 ID는 UNAUTHENTICATED, 비활성 등은 ACCOUNT_* 오류, 총괄 역할 부족은 ACCESS_DENIED, 담당 매장/역할 불일치는 STORE_ACCESS_DENIED다. MANAGER는 부매니저 전용 명령을 자동 우회하지 않는다.
이 서비스의 입력 ID는 향후 검증된 principal에서 전달해야 하며 요청 본문의 userId로 인증을 대체하지 않는다. 아직 로그인/JWT·업무 API와 연결한 상태는 아니다. 부트스트랩 거부 BOOTSTRAP_NOT_ALLOWED는 내부 실행 오류이며 새로운 공개 엔드포인트는 추가하지 않았다.


## Store 관리 API 구현 계약 (2026-11-10)

### 인증과 권한

- Spring Security Authentication이 인증 완료 상태이고 principal이 UserPrincipal이어야 한다. userId는 이 principal에서만 추출하며 요청 본문/쿼리/임의 헤더로 요청자를 선택하지 않는다.
- 서비스에서 DB의 ACTIVE 상태를 확인한다. 조회는 모든 ACTIVE 역할, 생성·수정·비활성화는 ACTIVE MANAGER만 허용한다. 부매니저의 소속 매장도 공통 마스터 변경 권한을 부여하지 않는다.
- Store 전용 STATELESS 보안 체인은 Basic/Form 로그인을 제공하지 않으며 기존 기본 로그인 사용자·검증되지 않은 Bearer 문자열을 사용자로 변환하지 않는다. 로그인/JWT 제공자는 후속 구현이다. 테스트에서는 서버 측 테스트 인증 객체를 주입하고 실제 필터·DB·서비스를 통과한다.
- CSRF 검사를 유지한다. 변경 요청에 CSRF 토큰이 없거나 잘못되면 ACCESS_DENIED/403이다. 그 외 인증 정보가 없거나 유효한 사용자 식별 계약이 아니면 UNAUTHENTICATED/401이며, DB의 비활성 상태는 ACCOUNT_* /403이다. 필터와 MVC 오류 모두 ApiError를 사용한다.

### 목록 — GET `/api/v1/stores`

| 파라미터 | 기본값 | 규칙 |
|---|---|---|
| page | 0 | 0 이상인 정수, 0부터 시작 |
| size | 20 | 1~100 |
| active | true | true는 활성, false는 비활성 매장 |

정렬은 항상 id ASC다. sort 파라미터로 변경할 수 없다. JPA offset 한계 때문에 page × size가 Integer.MAX_VALUE를 초과하면 400이다. 범위를 벗어난 페이지는 content가 빈 200 응답이며 totalElements는 필터 조건의 전체 개수다. 활성·비활성 전체 동시 조회 옵션은 이번 범위에 없다.

```json
{
  "content": [
    {"id": 1, "code": "SHOP-A", "name": "A매장", "active": true,
     "createdAt": "2026-11-10T01:02:03.123456Z", "updatedAt": "2026-11-10T01:02:03.123456Z"}
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

### 상세·생성·수정·비활성화

- GET `/stores/{id}`: 200 StoreResponse. 비활성 매장도 조회할 수 있다.
- POST `/stores`: `{code,name}`. code는 공백만 아닌 최대 40자, name은 공백만 아닌 최대 120자다. 201 StoreResponse 및 Location `/api/v1/stores/{id}`. code/name의 앞뒤 공백을 자동 제거하거나 대소문자를 변경하지 않는다. 코드 중복 비교는 기존 MySQL collation을 따른다.
- PATCH `/stores/{id}`: `{name}`만 허용, 200 StoreResponse. code·active·역할·사용자 ID 등 미허용 JSON 필드는 400이다. 비활성 매장의 이름도 변경할 수 있으며 재활성화하지 않는다.
- PATCH `/stores/{id}/deactivate`: 요청 본문이 필요 없으며 active=false로 변경하고 200 StoreResponse를 반환한다. 행을 삭제하지 않는다. 이미 비활성이면 updatedAt을 보존한다.
- StoreResponse는 id/code/name/active/createdAt/updatedAt의 6개 필드다. 양수가 아닌 ID·입력 오류는 VALIDATION_FAILED/400, 없는 매장은 STORE_NOT_FOUND/404, 중복 코드는 DUPLICATE_STORE_CODE/409다.
- 생성 시 중복 사전 검사와 DB UNIQUE를 모두 사용해 동시 생성 충돌도 409로 처리한다. 기존 V1~V3 및 DB 스키마는 변경하지 않는다.
- 이름 변경·비활성화는 서비스 트랜잭션에서 대상 Store를 PESSIMISTIC_WRITE(SELECT FOR UPDATE)로 읽고 변경한다. 같은 매장의 변경은 잠금 해제까지 기다리며 다른 매장 변경과 일반 조회는 계속 가능하다. 자동 재시도나 무기한 대기를 보장하지 않으며 잠금 대기 시간은 MySQL 설정을 따른다.


## 관리자 가입 심사 API 구현 계약 (2026-11-10)

### 공통 권한·응답

- 세 API 모두 UserPrincipal로 식별한 ACTIVE MANAGER만 실행한다. 직원·부매니저는 담당 매장과 무관하게 거부한다. 인증 정보·역할·계정 상태는 기존 인가 서비스를 재사용하며 요청의 사용자 ID 헤더나 역할 주장으로 대체하지 않는다.
- `/api/v1/admin/users/**` 전용 STATELESS 보안 체인은 Store와 같은 principal 계약과 CSRF 검사를 사용한다. 필터 오류는 공통 ApiSecurityErrorHandler로 반환한다. 로그인/JWT 제공자는 아직 없으므로 실제 계정으로 HTTP 로그인하는 기능은 이번 범위에 없다.
- UserReviewResponse는 id/name/email/role/status/homeStoreId/approvedBy/approvedAt/rejectionReason/createdAt/updatedAt의 11개 필드다. 비밀번호·해시·토큰·세션을 반환하지 않는다.

### GET `/admin/users/pending`

PENDING만 조회한다. page=0, size=20 기본값, size=1~100, id ASC 고정 정렬이며 sort 파라미터로 바꾸지 않는다. JPA offset 한계 때문에 page×size가 Integer.MAX_VALUE를 넘으면 400이다. 응답은 `{content,page,size,totalElements,totalPages}`이며 범위를 벗어난 페이지는 빈 content로 반환한다.

### POST `/admin/users/{id}/approve`

- 필수 JSON은 `{role,homeStoreId}`다. role은 STAFF 또는 ASSISTANT_MANAGER만 허용하고 homeStoreId는 양수이며 실제 ACTIVE 매장이어야 한다. MANAGER 부여는 이 API에서 허용하지 않는다.
- 요청의 approvedBy/approvedAt/status 등 추가 필드는 400으로 거부한다.
- 대상 PENDING 사용자 행 → 소속 Store 행 순서로 PESSIMISTIC_WRITE 잠금을 얻는다. 사용자 상태와 매장 활성 상태를 검사한 뒤 같은 트랜잭션에서 ACTIVE 전환 및 역할/소속/승인자/승인 시각/updatedAt을 저장한다. 승인자는 인증된 총괄 ID, 시각은 서버 Clock이다.
- 200 UserReviewResponse를 반환한다. 기존 이메일·이름·비밀번호 해시·createdAt은 보존한다.

### POST `/admin/users/{id}/reject`

- JSON `{reason?}` 또는 본문 생략을 허용한다. reason은 선택적 최대 500자이며 원문을 보존한다. 지정하지 않으면 null이다. 미허용 JSON 필드는 400이다.
- 대상 User 행을 PESSIMISTIC_WRITE로 잠그고 PENDING인지 검사한 뒤 REJECTED/rejectionReason/updatedAt을 저장한다. 승인자·승인 시각·소속을 설정하지 않으며 역할/비밀번호 해시를 변경하지 않는다.
- 거절 사유는 V4 users.rejection_reason에 저장한다. 별도 거절자/거절 시각 컬럼이나 심사 이력 테이블은 추가하지 않았다. 이번 흐름에서 거절 시각은 updatedAt이다.
- 200 UserReviewResponse를 반환한다. 거절 계정의 재가입·재심사·재활성화는 이번 범위에 없다.

### 오류·동시성

- 입력/ID/허용되지 않은 승인 역할: VALIDATION_FAILED/400.
- 없는 사용자: USER_NOT_FOUND/404, 없는 매장: STORE_NOT_FOUND/404.
- 비활성 매장: STORE_INACTIVE/409.
- PENDING이 아닌 사용자(이미 승인/거절/비활성 포함): USER_NOT_PENDING/409. 반복 요청은 기존 결과를 덮어쓰지 않는다.
- 같은 사용자에 대한 승인/승인 및 승인/거절 경쟁은 단 한 요청만 200, 나머지는 상태 재검사 후 409다.
- 승인 시 Store도 잠그므로 비활성화가 먼저 커밋하면 승인은 비활성 상태를 보고 거부한다. 승인이 먼저 커밋하면 이후 매장 비활성화는 가능하며 승인된 사용자를 자동 비활성화하거나 소속을 바꾸지 않는다.
- 현재 잠금은 대상 사용자와 소속 매장에 적용한다. 요청자 권한 변경까지 직렬화하거나 잠금 오류를 자동 재시도하지는 않는다.


## 로그인·Access JWT 구현 계약 (2026-11-11, Phase 3-1)

이 절은 이전 Store/가입 심사 절의 임시 인증 및 CSRF 설명을 대체한다. 기존 DTO·권한·행 잠금 규칙은 유지한다.

### POST `/api/v1/auth/login`

- 공개 JSON POST이며 CSRF를 검사하지 않는다. 필드는 email/password만 허용한다. 이메일은 strip/Locale.ROOT 소문자 정규화 후 필수·형식·최대 254자, 비밀번호는 필수·최대 72자이면서 UTF-8 최대 72바이트로 검증한다. 비밀번호 공백을 제거하지 않는다.
- 없는 이메일과 잘못된 비밀번호는 동일 INVALID_CREDENTIALS/401이다. 없는 사용자도 비교용 BCrypt 해시로 검증 작업을 수행하지만 모든 요청의 동일 실행 시간을 보장하는 것은 아니다.
- 비밀번호 일치 후 PENDING/REJECTED/INACTIVE는 해당 ACCOUNT_*/403, ACTIVE만 토큰을 발급한다. 잘못된 비밀번호로 계정 상태를 조회할 수 없다.
- 200 `{accessToken,tokenType:"Bearer",expiresIn,user}`. user는 id/name/email/role/status/homeStoreId의 6개 필드다. 비밀번호·해시·Refresh를 반환하지 않고 인증 쿠키·서버 세션을 생성하지 않는다. 응답은 Cache-Control: no-store 및 Pragma: no-cache다.

### Access 검증 및 업무 API

- Spring Security OAuth2 Resource Server의 표준 Bearer 필터와 Nimbus JwtEncoder/Decoder를 사용한다. HS256만 허용하고 외부 Base64 키(디코딩 32바이트 이상)로 발급/검증한다.
- 발급 claim: iss, aud, sub(양수 사용자 ID의 문자열), iat, exp, jti, token_use=access. 역할·이메일·비밀번호 등은 담지 않으며 JWT는 암호화된 데이터가 아니다.
- iss/aud 일치, sub의 양수 Long 정규 형태, iat/exp 필수와 시간 순서, 미래 iat/nbf 거부, token_use=access를 검사한다. exp는 현재 시각보다 커야 하며 만료 유예는 0초다. 모든 시간 검증은 주입된 Clock을 사용한다. 서명/형식/claim 실패는 UNAUTHENTICATED/401, 검증된 토큰 만료는 TOKEN_EXPIRED/401이며 필터 응답은 공통 ApiError와 WWW-Authenticate: Bearer다.
- 인증 성공 시 UserPrincipal(userId)로 변환한다. 기존 Store/심사/내 정보 서비스의 DB 상태·역할 검사를 유지하므로 계정 비활성화·역할 변경은 다음 요청에 반영된다. JWT의 role 주장으로 권한을 부여하지 않는다.
- 인증 토큰은 Authorization 헤더만 받는다. 쿠키/query parameter/HTTP Basic/Form 로그인/기존 HttpSession으로 인증하지 않는다.
- 공개 범위는 가입/로그인 POST 두 개다. 나머지는 STATELESS Bearer 보호다. 현재 구현한 Store/관리자 User/내 정보 경로는 Bearer 전용이므로 CSRF를 제외한다. CSRF 전체 해제는 하지 않으며 아직 없는 Refresh/Logout 쿠키 인증 정책은 후속 단계에서 정의한다.
- CORS는 설정된 origin만 허용하며 기본 http://localhost:5173, GET/POST/PATCH/OPTIONS, Authorization/Content-Type 헤더다. credentials는 false다. CORS 거부는 Spring CORS 처리기의 403이며 인증 오류 ApiError와는 별개다.

### GET `/api/v1/users/me`

검증된 UserPrincipal의 DB 사용자가 ACTIVE인지 확인한 뒤 위 user DTO를 200/no-store로 반환한다. 없는/삭제된 사용자 ID는 UNAUTHENTICATED/401이고 비활성 등은 ACCOUNT_*/403이다. 요청 본문의 사용자 ID로 대상을 선택하지 않는다.

### 설정·제외 범위

웹 기동 시 JASHOP_JWT_SECRET_BASE64는 필수다. issuer 기본 https://jashop.local, audience jashop-api, Access TTL 기본 900초(설정 1~86400초)이며 이는 구현 기본값으로 운영 TTL 정책은 별도 검토한다. 비웹 관리자 부트스트랩은 JWT 설정 없이 실행한다. Refresh/AuthSession/로그아웃·자동 연장·로그인 실패 제한은 이번 범위에서 추가하지 않는다. 새 DB 스키마나 V5는 필요하지 않다.


## Refresh·로그아웃 확정 구현 계약 (2026-11-11, Phase 3-2)

이 절은 이전 3-1의 Access-only 로그인/CSRF·CORS·TTL 설정 설명을 대체한다. 로그인 응답 JSON 필드는 동일하며 Refresh 원문은 추가하지 않는다.

### 확정 정책과 상태

- Access 900초 고정. JASHOP_JWT_ACCESS_TTL_SECONDS는 900만 허용한다.
- Refresh는 최초 로그인부터 604800초(7일) 절대 만료. 회전 시 동일 expiresAt을 승계한다.
- 로그인마다 별도 familyId. 정상 회전은 기존 Access를 폐기하지 않지만 계열 만료·로그아웃·재사용 폐기는 해당 계열의 모든 Access를 다음 요청부터 거부한다.
- Access에 sid(UUID 계열 ID)를 필수로 추가하고 MAC/claim 검증 후 DB 활성 계열 여부를 확인한다. 없는/다른 사용자/폐기/만료 계열은 UNAUTHENTICATED/401이다. 기존 sid 없는 Access는 재로그인한다.
- 재사용은 엄격하게 해당 계열 전체를 폐기하며 다른 계열은 유지한다. 같은 Refresh의 동시 요청/응답 유실 재시도도 재사용에 해당할 수 있다. 진행 중인 이미 인증된 요청까지 취소하지는 않는다.

### CSRF·Origin·쿠키

- GET `/auth/csrf`: 공개, no-store, JSON `{token,headerName}` 및 Secure/HttpOnly/SameSite=Strict/Path=/api/v1/auth의 XSRF-TOKEN 쿠키. token은 XOR 마스킹 값이고 headerName은 X-XSRF-TOKEN이다. 서버 HTTP 세션을 생성하지 않는다.
- POST `/auth/login`, `/auth/refresh`, `/auth/logout` 모두 명시적으로 허용된 Origin과 유효한 CSRF 쿠키/헤더 쌍을 요구한다. 누락·잘못된 값은 403이다. 보호 검사가 실패하면 로그인 계열을 생성·폐기하지 않는다.
- 쿠키 인증 체인은 Bearer를 검사하지 않으므로 만료/잘못된 Access 헤더가 재발급·로그아웃을 가로막지 않는다. Refresh 원문은 전용 쿠키에서만 받으며 JSON/query/Authorization은 대체 인증 수단이 아니다.
- Refresh 쿠키: `__Secure-jashop_refresh`, Secure, HttpOnly, SameSite=Strict, Path=/api/v1/auth, 최초 만료까지 남은 초를 Max-Age로 사용한다. 삭제는 같은 속성·Path에 Max-Age=0으로 수행한다.
- CORS는 명시적 origin(와일드카드 금지), credentials=true, Authorization/Content-Type/X-XSRF-TOKEN, GET/POST/PATCH/OPTIONS를 허용한다. HTTPS·같은 사이트 배포가 필요하며 브라우저는 fetch credentials 포함으로 사용한다.

### POST `/auth/login`

기존 입력/비밀번호/계정 상태 검증 후 V5 AuthSession 루트를 생성한다. Access JSON 및 Refresh 쿠키를 커밋 후 전달한다. Root는 무작위 familyId, SHA-256 tokenHash, 7일 만료를 가지며 토큰 원문·해시를 JSON/로그에 노출하지 않는다.

### POST `/auth/refresh`

- body 없음. 성공은 200과 기존 LoginResponse JSON(새 Access/현재 사용자), 새 Refresh 쿠키, no-store다. Access가 만료돼도 호출할 수 있다.
- 32바이트 무작위 Refresh를 해시로 조회해 루트 ID만 읽고, 루트 PK 행 → 현재 토큰 행 → 사용자 행 순서로 PESSIMISTIC_WRITE 잠금을 얻는다. 일반 조회의 과거 스냅샷/영속성 컨텍스트가 잠금 후 최신 상태 검사를 대체하지 않도록 토큰도 locking read한다.
- 정상 상태는 새 세션을 같은 계열/같은 expiresAt으로 추가하고 이전 revokedAt/replacedById를 기록한다. 새 토큰·쿠키는 트랜잭션 커밋 후 응답한다.
- 없는/잘못된/이미 폐기한 계열: REFRESH_TOKEN_INVALID/401. 절대 만료: REFRESH_TOKEN_EXPIRED/401. 회전된 이전 토큰 재사용: REFRESH_TOKEN_REUSED/401. 사용자 비활성 등: ACCOUNT_*/403.
- 만료/재사용/비활성 감지 시 계열 폐기를 저장하고 정상적으로 커밋한 뒤 Controller가 오류를 반환한다. 실패 예외로 폐기 기록이 롤백되지 않는다. 이러한 인증 실패 응답은 Refresh 쿠키를 제거한다.

### POST `/auth/logout`

body·유효 Access 필요 없음. 알려진 Refresh(회전된 이전 토큰 포함)의 계열을 잠그고 계열 폐기와 토큰 폐기를 커밋한 뒤 204/no-store/Refresh 쿠키 삭제를 반환한다. 누락/알 수 없는 쿠키는 특정 계열을 식별할 수 없으므로 다른 계열을 변경하지 않고 204로 쿠키만 제거한다. 반복 호출은 최초 폐기 시각을 유지한다.
Refresh와 로그아웃이 경쟁해도 루트 PK 잠금 때문에 로그아웃 완료 뒤 해당 계열을 되살리지 않는다. DB 실패 시 성공 204로 위장하거나 쿠키를 먼저 제거하지 않는다. 브라우저 응답 순서 때문에 폐기된 쿠키가 나중에 저장될 수 있으나 서버는 이를 거부한다.


## 근무 일정 구현 계약 (2026-11-12, Phase 4)

모든 경로는 /api/v1 하위이며 유효한 Access Bearer와 ACTIVE 계정이 필요하다. CSRF 쿠키로 인증하지 않는다.

| Method | 경로 | 권한 / 응답 |
|---|---|---|
| POST | /work-schedules | MANAGER / 201 및 Location |
| GET | /work-schedules/me | 본인 / 페이지 |
| GET | /work-schedules | MANAGER 또는 담당 매장 AM / 페이지 |
| GET | /work-schedules/{id} | 본인, MANAGER, 일정 매장 AM / 200 |
| PATCH | /work-schedules/{id} | MANAGER / 200 |
| POST | /work-schedules/{id}/cancel | MANAGER / 200 |

생성 본문은 `{userId,storeId,startAt,endAt}`이다. userId/storeId는 양의 정수, startAt은 필수 오프셋 포함 ISO 8601, endAt은 nullable이다. 대상 직원 ACTIVE, 매장 ACTIVE를 확인한다. 직원 소속과 다른 매장 일정도 생성할 수 있다.
수정 본문은 `{storeId,startAt,endAt}` 전체 교체다. userId/상태/감사 필드 등 미허용 필드를 보내면 400이다. endAt 생략은 null과 동일하다. 응답 시각은 UTC Z, DB는 UTC datetime(6), workDate는 서울 기준이다. 종료는 시작보다 늦고 같은 서울 날짜여야 하며, 09~19시를 하드코딩하지 않는다.

조회는 `fromDate=2026-11-01&toDate=2026-11-30&page=0&size=20`이며 두 날짜는 필수·양 끝 포함·fromDate<=toDate다. 매장 목록은 storeId가 필수다. page>=0, size=1~100, offset은 int 범위이며 날짜 연도는 1000~9998이다. 정렬은 startAt ASC, id ASC 고정이다. 취소 일정과 비활성 매장의 이력도 조회한다. 내 일정은 요청 userId가 아니라 principal만 사용한다.
응답 페이지: `{content,page,size,totalElements,totalPages}`. 일정: `{id,userId,storeId,workDate,startAt,endAt,status,createdBy,updatedBy,cancelledBy,cancelledAt,createdAt,updatedAt}`.

체크인 기록이 하나라도 있으면 수정/취소는 409 WORK_SCHEDULE_CHECKED_IN이다. 예정 시작 시각 경과만으로는 차단하지 않는다. CANCELLED 일정의 수정/반복취소와 직원/서울 근무일 활성 중복은 409 WORK_SCHEDULE_CONFLICT다. 취소 후 같은 날 신규 일정 생성은 가능하다. 존재하지 않는 일정/사용자/매장은 각각 404 WORK_SCHEDULE_NOT_FOUND/USER_NOT_FOUND/STORE_NOT_FOUND다. 다른 사람·타 매장 접근은 403, 입력 오류·야간 일정은 400이다.

체크인 API는 이번 범위 밖이다. attendances 테이블만 가드/후속 구현 기반으로 생성했으며, 후속 체크인은 User → WorkSchedule 잠금 및 SCHEDULED 검증에 참여해야 한다.


### 매니저 일정 등록용 직원 목록과 일괄 배정

- `GET /api/v1/work-schedules/roster?date=2027-01-01`은 서울 근무일 기준 활성 계정의 이름·역할·기본 소속 매장과 활성 일정 ID·실제 배정 매장을 반환한다. 일정이 없거나 당일 일정이 취소된 직원은 일정 ID가 비어 있다. 다른 매장에 이미 등록된 일정도 반환한다.
- `POST /api/v1/work-schedules/batch`은 userIds(중복 없는 1~100개), assignment, 선택적 storeId, startAt, 선택적 endAt을 받는다. HOME_STORE는 직원별 활성 기본 매장을 사용한다. SELECTED_STORE는 지정한 활성 매장 한 곳을 사용한다. 타 매장으로 등록해도 기본 소속은 유지된다.
- 두 경로는 ACTIVE MANAGER 전용이다. 이미 등록된 직원이 포함되거나 매장이 유효하지 않으면 일괄 등록 전체가 롤백된다. 단건 생성과 수정·취소의 기존 계약은 유지한다.

## 출퇴근 구현 계약 (2026-11-14, Phase 5-1)

| Method | /api/v1 하위 경로 | 요청 / 응답 |
|---|---|---|
| POST | /attendances/me/check-in | JSON {workScheduleId} / 200 |
| POST | /attendances/me/check-out | 본문 없음, X-Attendance-Id와 Idempotency-Key 헤더 필수 / 200 |
| GET | /attendances/me/current | 본인 활성 출근, 없으면204/있으면200 |

모두 유효한 Bearer와 ACTIVE 본인만 허용한다. MANAGER도 다른 사람을 대신 체크인/아웃할 수 없다. 체크인 대상은 본인의 SCHEDULED 일정과 ACTIVE 매장이어야 하고 서버 시각의 서울 날짜가 workDate여야 한다. 그날이면 예정 시작 전 체크인도 허용한다. checkInAt은 실제 서버 시각, recordedCheckInAt은 실제/예정 중 늦은 시각이다. 출퇴근 시각은 요청으로 지정할 수 없다.
응답: {id,workScheduleId,checkInAt,recordedCheckInAt,checkOutAt,recordedCheckOutAt,approvalStatus,approvedBy,approvedAt}. 모든 시각은 UTC Z이며 no-store다. 운영 퇴근 기록·승인 API는 아직 없다.

체크아웃 예시:
```http
POST /api/v1/attendances/me/check-out
Authorization: Bearer {accessToken}
X-Attendance-Id: 801
Idempotency-Key: 8e477ae5-080f-409a-b50c-906f46d545ef
```
키는 ASCII 영문/숫자/._:- 1~128자로 대소문자 구분이며 사용자별 범위다. 새 작업에는 새 키, 동일 작업 재시도에는 같은 키와 같은 대상 ID를 보낸다. 헤더 누락/잘못된 ID/키/비어 있지 않은 본문은400이다. 쿠키·쿼리 파라미터로 인증/필수 헤더를 대체하지 않는다. CORS 허용 헤더에도 두 커스텀 헤더를 추가했다.
같은 키·같은 대상은 최초 성공 응답을 재생한다. 같은 키·다른 대상은409 IDEMPOTENCY_KEY_CONFLICT다. 키와 무관하게 이미 체크아웃한 본인 대상은 현재 저장된 해당 결과를200으로 반환하며 checkout 시각을 덮어쓰지 않는다. 과거 요청 때문에 현재 활성 근무를 대신 종료하지 않는다. 키는 자동 정리하지 않는다. 키 기록 삭제 후 키와 대상을 모두 변조하는 동일 사용자 인증 요청은 방어 범위 밖이다.

출근 없음은 current204, 잘못된 대상은404 ATTENDANCE_NOT_FOUND, 타인 대상은403 ACCESS_DENIED, 당일 외 체크인은409 ATTENDANCE_CHECK_IN_DATE, 중복 체크인은409 ALREADY_CHECKED_IN, 다중 활성/서버시각 역전은409 ATTENDANCE_INVALID_STATE다. 체크아웃 기록과 키 응답 저장 실패는 함께 롤백된다.
지원 이동·배정 검증, 이력 목록, 운영 승인·공지와 서명 증표는 후속이다. 활성 매장만 체크인하지만 출근 이후 매장이 비활성화돼도 본인 체크아웃은 가능하다.


## 이력·운영 퇴근 승인 구현 계약 (2026-11-18, Phase 5-2)

| Method | /api/v1 하위 경로 | 권한 / 응답 |
|---|---|---|
| GET | /attendances/me | ACTIVE 본인 / 페이지200 |
| GET | /attendances | ACTIVE MANAGER 또는 담당 매장 AM / 페이지200 |
| POST | /attendances/{id}/approve | ACTIVE 일정 매장 AM(본인 포함) / 200 |

목록: fromDate/toDate 필수, 서울 workDate 기준 양 끝 포함, page=0/size=20(1~100), checkInAt ASC/id ASC 고정. 매장 목록 storeId 필수. approvalStatus=PENDING 또는 APPROVED 선택이며 생략 시 전체다. 본인 목록은 요청 userId를 사용하지 않는다. 늦게 다음 날 체크아웃했어도 원래 근무일로 조회한다. 비활성 매장 이력도 조회한다. 잘못된 필터/날짜/페이지400, 권한 밖403, 매장 미존재404. no-store.
페이지는 {content,page,size,totalElements,totalPages}이며 content는 {id,workScheduleId,userId,storeId,workDate,checkInAt,recordedCheckInAt,checkOutAt,recordedCheckOutAt,approvalStatus,approvedBy,approvedAt,closedAt,closureType,selfApproved}다. 일정은 한 페이지씩 일괄 조회한다. selfApproved는 승인자ID=직원ID인 경우 true다.

승인 본문은 {recordedCheckOutAt:"2026-11-18T18:00:00+09:00"}이다. 오프셋은 필수이고 서울00/30분·초/소수초0, 인정 출근 이상, 동일 근무일, 승인 서버 시각 이하를 검증한다. 차이 사유는 필수가 아니며 이번 본문에 사유 필드는 없다. 미허용 승인자/상태/시각 필드는400이다. MANAGER의 승인 우회는 없다. 기록 대상 직원 소속 대신 일정 매장을 검증한다.

| 직원 체크아웃 상태 | 승인 처리 |
|---|---|
| 이미 입력 | 원본 checkOutAt 및 EMPLOYEE_CHECKOUT 종료 시각 유지, 운영 퇴근·승인 정보만 기록 |
| 누락 | checkOutAt=NULL 유지, closedAt=승인 서버 시각, closureType=ASSISTANT_APPROVAL, 운영 퇴근·승인 정보 기록 |

종료 여부는 closedAt으로 판단한다. 누락 승인 후 current204, 다음 근무 체크인 가능, 늦은 직원 체크아웃은 승인 결과를200으로 반환하고 checkOutAt을 채우지 않는다. approvedAt/closedAt은 처리 시각, recordedCheckOutAt은 현장 운영 인정 시각이므로 서로 다를 수 있다.
시각 단위 오류400 INVALID_CHECKOUT_TIME_UNIT, 범위 오류400 VALIDATION_FAILED, 반복승인409 ATTENDANCE_ALREADY_APPROVED, 미존재404 ATTENDANCE_NOT_FOUND다. 승인자/대상 User ID ASC → 일정 → 출퇴근 잠금으로 동시 승인·체크아웃을 제어하며 승인 실패 시 종료도 롤백한다.
기존 체크아웃 키는 최초 응답을 재생하고 최신 승인 결과로 덮어쓰지 않는다. 최신 상태는 이력으로 확인한다. 실제 출근/퇴근 원본을 정정하거나 승인 후 재승인하는 API는 추가하지 않는다. 퇴근 안내·지원 이동 검증은 후속이다.


## 퇴근 안내 구현 계약 (2026-11-19, Phase 5-3)

| Method | /api/v1 하위 경로 | 권한 / 응답 |
|---|---|---|
| POST | /checkout-notices | ACTIVE 일정 매장 AM / 201 |
| GET | /checkout-notices/me | ACTIVE 본인 수신 이력 / 페이지200 |
| GET | /checkout-notices | ACTIVE MANAGER 또는 담당 매장 AM / 페이지200 |
| POST | /checkout-notices/{id}/acknowledge | ACTIVE 대상 본인 / 200 |

생성 본문: {workScheduleIds:[701,702],plannedCheckOutAt:"2026-11-19T18:30:00+09:00"}. ID는1~100개 양의 정수, null/중복/빈 목록 금지. 시각은 오프셋 필수·서울00/30분·초/소수초0, 잠금 획득 후 서버 현재 시각보다 엄격히 이후, 같은 서울 근무일이어야 한다. 대상은 당일 SCHEDULED 일정으로 실제 체크인했고 closedAt=NULL이어야 한다. 직원 기본 소속이 아닌 일정 매장을 검증한다. 한 명이라도 실패하면 전체가 저장되지 않는다.
201 응답은 {notices:[...]}이며 입력 순서를 유지한다. Notice는 {id,workScheduleId,userId,storeId,workDate,plannedCheckOutAt,sentBy,sentAt,acknowledgedAt}. 모든 시각은 UTC Z, no-store다. 재공지는 새 행이며 이전 안내/확인 정보를 보존한다. 안내 생성/확인으로 일정·출퇴근·운영 승인/종료를 변경하지 않는다.

목록은 fromDate/toDate 필수(서울 발송일 기준 양 끝 포함), page0/size20(최대100), sentAt/id DESC 고정이다. 매장 목록에는 storeId가 필수다. page>=0/offset int 범위, 날짜 연도1000~9998, 시작일<=종료일. 페이지 응답은 {content,page,size,totalElements,totalPages}. 본인 목록은 JWT 사용자만 기준으로 삼는다. 부매니저는 담당 일정 매장의 확인 이력을 보고 MANAGER는 모든 매장을 조회할 수 있다.

확인은 본문 없이 요청한다. 다른 사람·MANAGER·발송자가 대리 확인할 수 없다. 반복/동시 확인에도 최초 서버 acknowledgedAt을 보존한다. 과거/이미 근무 종료한 안내도 본인이 확인할 수 있다. 재공지의 확인 상태는 각각 별도다.

오류: 입력/중복 ID/과거·다른 근무일 시각400 VALIDATION_FAILED, 단위400 INVALID_NOTICE_TIME_UNIT, 부적격 근무409 CHECKOUT_NOTICE_TARGET_INVALID, 일정 미존재404 WORK_SCHEDULE_NOT_FOUND, 안내 미존재404 CHECKOUT_NOTICE_NOT_FOUND, 타 매장/타인 확인403. 일반 직원·MANAGER는 생성할 수 없다. 익명/폐기 토큰은401이다.
생성 잠금은 참여 User ID ASC → 일정 ID ASC → 출퇴근, 확인은 본인 User → 일정 → Notice이다. 부분 INSERT 오류 시 전체 롤백한다. V9만 추가하며 푸시/실시간 전송과 별도 생성 멱등 키는 아직 없다.
