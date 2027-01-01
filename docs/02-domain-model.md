# 02. 도메인 모델 및 비즈니스 규칙

## 현재 제품 기준 — 활동과 현장 위치 합성

- Attendance가 근무의 기준이다. 기본 소속은 인가에 사용한다. 일정 매장은 지원 출발 전과 복귀 후 배치의 기준이다.
- FieldActivity는 일반 업무와 지원 배정을 기록한다. 배정은 ASSIGNED, 본인 출발은 OUTBOUND, 업무 완료 후 복귀 중은 RETURNING, 복귀 확인은 COMPLETED다. 지원은 ARRIVED에서 지원 매장에 근무한다.
- SupportRequest는 두 매장의 요청·결정·정원을 저장한다. 승인과 직원별 배정 생성은 한 트랜잭션에서 처리한다.
- StockFetchRequest는 창고로 출발한 시각과 확보 불가 뒤 복귀한 시각을 기록한다. 새 화면은 출발을 따로 기록한다. 기존 확보 API의 호출 계약을 유지한다.
- 직원 행을 잠근 상태에서 일반 업무·지원·가져오기·근무 종료의 충돌을 검증한다. 지원 매장에 도착한 직원은 현지 업무를 할 수 있다. 지원 복귀 전 현지 업무를 끝내야 한다.
- StaffBoardService는 권한별 응답을 만든다. 지원을 보낸 팀에는 지원 장소와 시작 시각을 제공한다. 현지 업무 ID·업무명·외근 장소는 제외한다.

**기준:** 2026-11-05 · [확정] 비즈니스 요구 / [권장] 구현 전략 / [미결] 정책 결정을 구분한다. 모든 저장과 API는 `/api/v1` 및 MySQL을 업무 진실 원천(Source of Truth)으로 사용한다.

**구현 범위(2026-11-11 코드 기준):** 17개 목표 엔티티 중 Store와 User 영속성을 구현했다.
Store 조회/관리 Service/API를 구현했다. 모든 ACTIVE 사용자는 조회하고 MANAGER만 생성·이름 변경·비활성화한다. 목록은 활성 여부 필터와 페이지 조회, ID 오름차순 정렬을 제공한다. 이름 변경·비활성화는 대상 행 잠금으로 직렬화한다.
User는 가입 대기 생성·역할/상태 enum·Repository까지 구현했다. 회원가입 API와 비밀번호 해시 처리를 구현했다. 승인·거절 상태 전이와 관리자 심사 API를 구현했다. 사용자 비활성화 전이, AuthSession 및 나머지 업무 서비스는 설계 단계다.
공통 패키지나 ErrorCode에 해당 기능의 이름이 있어도 기능 구현 완료를 의미하지 않는다.

## 1. 도메인 경계와 핵심 책임

| 도메인 | 엔티티 | 책임 |
|---|---|---|
| Identity & Store | User, Store, AuthSession | 사용자 자격·매장 소속·Refresh 세션 수명주기 |
| Workforce | WorkSchedule, Attendance, CheckOutNotice | 예정 근무, 실제 출퇴근 원본, 퇴근 안내/운영 승인 |
| Support | SupportRequest, StaffAssignment | 매장 간 지원 요청·직원 이동 및 복귀 |
| Catalog & Stock | Product, ProductVariant, StorageLocation, StockRecord, StockFetchRequest, StockVerification | 상품 옵션·위치·마지막 수동 확인값·확인 업무·이력 |
| Notification | Notification, PushSubscription, NotificationDelivery | 알림함, 브라우저 구독, 비동기 전송·재시도 |

**업무 도메인은 총 17개 MySQL 테이블**이다. 초기 관리자 일회성 생성 보호용 운영 테이블 `manager_bootstrap`은 별도로 추가했다(D-20261110-01). 목표는 업무 17개 + 운영 1개이며 Flyway 이력은 별도다.

## 2. 사용자·매장 모델

### User

**현재 구현:** `createPending(email, passwordHash, name, now)`로 일반 가입을 생성하며 역할·소속·승인 정보를 외부 입력으로 받지 않는다. 이메일은 `strip()` 후 `Locale.ROOT`로 소문자화한다. 회원가입 DTO에서 이메일 형식과 비밀번호 8~72자·UTF-8 최대 72바이트를 검증하며, 가입 서비스에서 BCrypt 비용 12 해시를 생성한다. 비밀번호 공백은 제거하지 않는다. `homeStoreId`와 `approvedBy`는 ID 값으로 매핑하고 DB FK로 참조를 보호한다. 저장 시각은 Store와 동일한 UTC DATETIME(6)이다. 운영 전용 `createInitialManager`는 ACTIVE/MANAGER/소속 없음으로 생성한다. 초기 관리자의 approvedBy/approvedAt은 null이며 생성 근거는 manager_bootstrap에 기록한다. UserAuthorizationService는 ACTIVE 상태와 총괄/담당 매장 부매니저 권한을 검증한다. User.approve는 PENDING을 STAFF/ASSISTANT_MANAGER의 ACTIVE로 전환하고 소속/승인자/승인 시각을 기록한다. User.reject는 PENDING을 REJECTED로 전환하고 선택적 사유(최대 500자)를 저장한다. 승인·거절 재실행은 409로 거부한다.

- 식별: `id`, 유일한 `email`, 비밀번호 해시.
- 프로필: `name`, `role`, `status`, `homeStoreId`, 가입/승인/비활성화 시각.
- 역할 `STAFF`, `ASSISTANT_MANAGER`, `MANAGER`와 상태 `PENDING`, `ACTIVE`, `REJECTED`, `INACTIVE`는 **서로 독립적인 개념**이다.
- [확정] 가입 시 `PENDING`, 서버 지정 기본 역할 `STAFF`; 가입자가 직접 `role`이나 `homeStoreId`를 확정할 수 없다.
- [확정] 총괄 승인 시 직원/부매니저의 `homeStoreId` 필수. MANAGER는 선택적.
- [확정] 부매니저의 관리 대상 매장은 `homeStoreId`로 모델링한다. 한 매장에 여러 명이 배정될 수 있다.
- [권장] 권한의 최신성 확인은 매 요청 시 DB 또는 무효화 가능한 인증 상태 검사로 보완한다. 계정 비활성화 후 기존 Access JWT만 믿어 계속 사용하게 하면 안 된다.

### 가입 심사 구현

UserReviewService는 ACTIVE MANAGER 인가 후 대상 User 행을 잠근다. 승인은 추가로 Store 행을 잠가 ACTIVE를 검사한다. 잠금 순서는 대상 User → 소속 Store이며 상태 전이와 저장은 같은 트랜잭션이다. 승인/승인 또는 승인/거절 경쟁에서 한 번만 성공한다. 승인 후 나중에 매장이 비활성화돼도 기존 사용자를 자동 변경하지 않는다.
V4 rejectionReason은 선택적 거절 사유다. 거절자의 별도 감사 필드는 없고 거절 시각은 updatedAt에 기록한다. 심사 목록·응답은 비밀번호 해시를 제외한 DTO로 제공한다. 로그인·Access JWT는 3-1에서 구현했다. Refresh·로그아웃은 3-2로 구현했고 재심사·역할 변경/비활성화 API는 미구현이다.

### Store

- 공통 매장 마스터: `id`, `name`, `code`, `active`, 생성/수정 시각.
- 삭제보다는 `active=false`를 권장한다. 연관된 근무 일정·지원 요청·창고 위치 기록을 보존해야 한다.
- 과거에 지원한 매장, 현재 근무 매장, 기본 소속 매장은 다른 개념이므로 필드 혼용을 피한다.

### Access 인증 구현

로그인은 기존 BCrypt 해시를 검증한 후 ACTIVE 계정에만 Access JWT를 발급한다. JWT는 사용자 ID와 검증 claim만 담고 역할/상태는 기존 DB 서비스에서 확인한다. 내 정보 조회도 같은 ACTIVE 검사를 사용한다. 계정/매장 데이터 구조는 바꾸지 않았으며 Refresh/AuthSession·로그아웃도 3-2로 구현했다.

### AuthSession

**구현(3-2):** V5 auth_sessions에서 최초 로그인부터 7일 만료를 유지하며 토큰별 행을 추가한다. 가장 작은 ID의 루트 행에 계열 폐기 시각을 보존한다. 정상 회전의 revokedAt과 루트의 familyRevokedAt은 별개다. Access는 15분이며 sid로 계열 상태를 매 요청 조회하므로 로그아웃/재사용/7일 만료 뒤 다음 요청부터 거부된다. User 비활성 상태의 재발급은 계열도 폐기한다. 요청 이미 실행 중인 업무를 취소하는 기능은 아니다.

- Refresh Token 원문을 보관하지 않는다. `tokenHash`, `userId`, `familyId`(회전 계열), `expiresAt`, `revokedAt`, `replacedBy` 등의 필드로 발급·회전·폐기한다.
- Refresh 회전 시 이전 토큰을 폐기하고 새 토큰을 발급한다. 재사용 탐지 시 관련 세션을 무효화하는 정책은 [권장]이며 동시 Refresh 경쟁을 통합 테스트한다.
- 로그인하지 않은 PENDING 가입자의 승인 상태 안내는 최소한의 공개 API 응답으로 처리하고, 업무 API 사용을 허용하지 않는다.

## 3. 근무 관리: 세 시간은 서로 다르다

### WorkSchedule

```text
startAt = 매니저가 공지한 예정 출근 시각 (필수)
endAt   = 예정 퇴근 시각 (nullable)
```

- 경기일: 퇴근 시각이 정해지지 않을 수 있으므로 `endAt=null`.
- 비경기일: 실제 운영 사례는 09:00~19:00. 일률적으로 모든 비경기일을 하드코딩하지 않는다.
- 일정은 총괄 매니저가 생성·변경·취소한다. 취소는 `CANCELLED`로 보존한다.
- [권장] MVP에서 직원별 **한국 시간 기준 근무일에 활성 일정 하나**. `workDate`를 저장·인덱싱하거나 생성 컬럼으로 관리하면 날짜 기반 유일성을 DB에서 구현하기 쉽다. 종료 미정 일정을 시간 구간 검사만으로 보호할 수 없다.
- [권장] 동일 직원의 일정 생성·변경은 User 행 `PESSIMISTIC_WRITE` 등 동일한 직렬화 규칙을 사용한다. 활성 일정 유일성은 DB 제약으로 추가 방어한다.

### Attendance

**한 WorkSchedule당 최대 하나**. `UNIQUE(work_schedule_id)`.

| 필드 | 의미 | 작성자/시점 |
|---|---|---|
| `checkInAt` | 실제 체크인 서버 시각 | 본인 체크인 성공 시 서버 |
| `checkOutAt` | 실제 체크아웃 서버 시각 | 본인 체크아웃 성공 시 서버 |
| `recordedCheckOutAt` | 30분 단위로 지정된 운영상 퇴근 시각 | 기본 일정 매장 부매니저 승인 시 |
| `approvalStatus` | PENDING 또는 APPROVED | 초기 PENDING, 승인 후 APPROVED |
| `approvedBy`, `approvedAt` | 운영 기록 승인자 및 서버 시각 | 승인 성공 시 |

```text
WorkSchedule(SCHEDULED)
    └─ check-in -> Attendance(checkInAt=서버시각, checkOutAt=null, approval=PENDING)
          └─ check-out -> Attendance(checkOutAt=서버시각, approval=PENDING)
                └─ approve -> recordedCheckOutAt=관리자 입력, approval=APPROVED
```

- [확정] 실제 시각은 운영 기록/퇴근 안내로 덮어쓰지 않는다. 직원에게 퇴근 안내를 보냈어도 실제 체크아웃된 것은 아니다.
- [확정] 승인 시 기록 시각의 **서울 현지 분은 00/30, 초/소수 초 0**. 자동 내림·반올림·올림 금지.
- [확정] 출퇴근 원본을 인위적으로 조정하는 기능은 감사·권한 설계 전에는 만들지 않는다. 실제 근로시간과 급여를 허위로 계산하는 용도로 사용하지 않는다.
- [권장] 승인 후 재승인은 수정하지 않고 409, 동일 값의 단순 재시도는 이전 결과를 반환할 수 있다.
- [확정] 지원 직원의 출퇴근 승인은 원래 **WorkSchedule.storeId**를 관리하는 부매니저가 담당한다. 지원받은 매장의 부매니저가 아니다.
- [확정] ASSIGNED/ARRIVED/RETURNING 상태인 직원은 일반 체크아웃을 할 수 없다. RETURNED 또는 합법적 취소 후 가능.
- [권장] 여러 요청이 동시에 체크인/체크아웃/지원 배정을 시도해도 직원별 직렬화 규칙을 공유하도록 한다.

### CheckOutNotice

- 실제 현장 운영에 따라 부매니저가 선택된 직원들에게 퇴근 안내를 일괄 발송.
- `plannedCheckOutAt`은 예정 안내 시각이며 WorkSchedule.endAt을 수정하지 않는다.
- 같은 일정에 여러 번 재안내할 수 있어야 한다. **공지 행은 append-only**로 추가한다.
- `acknowledgedAt`은 직원 본인이 읽었음을 의미하며 체크아웃 완료/퇴근 기록 승인과 무관하다.
- 여러 직원에게 발송할 때는 대상 일정·관리 매장을 전부 검증한 뒤 한 트랜잭션으로 일괄 생성한다.

## 4. 인력 지원: 요청과 실제 이동은 별도 Aggregate

### SupportRequest

필드: `requestingStoreId`, `targetStoreId`, `requestedBy`, `requestedCount`, `reason`, `status`, `respondedBy`, `respondedAt`, `createdAt`.

```mermaid
stateDiagram-v2
    [*] --> REQUESTED
    REQUESTED --> APPROVED: 대상 매장 부매니저 승인
    REQUESTED --> REJECTED: 대상 매장 부매니저 거절
    REQUESTED --> CANCELLED: 권한자 취소
    APPROVED --> IN_PROGRESS: 실제 직원 배정
    APPROVED --> CANCELLED: 배정 전 취소 [권장]
    IN_PROGRESS --> COMPLETED: 약속된 지원 인원 전원 복귀
```

- [확정] 지원을 **받는** 매장의 부매니저가 요청한다. 직원을 **보내는** 매장의 부매니저가 승인·거절·배정한다.
- `requestedCount>=1`, 서로 다른 두 매장, 대상 매장 활성 검증.
- 여러 부매니저가 동시에 승인/거절할 수 있다. `WHERE status='REQUESTED'` 조건부 UPDATE로 하나의 응답만 성공시킨다.
- [확정] 요청 인원보다 많이 배정할 수 없다. 활성 배정·이미 복귀한 지원 이력을 카운트할 때 정책을 명확히 한다.
- [미결] 요청 인원을 충족하지 못하는 부분 배정의 종료 방식. 임의로 `COMPLETED`라 표시하지 않는다.

### StaffAssignment

필드: `supportRequestId`, `userId`, `fromStoreId`, `toStoreId`, `assignedAt`, `arrivedAt`, `returnStartedAt`, `returnStartedBy`, `returnedAt`, `status`.

```mermaid
stateDiagram-v2
    [*] --> ASSIGNED
    ASSIGNED --> ARRIVED: 배정 직원의 도착 확인
    ASSIGNED --> CANCELLED: 도착 전 취소 [권장]
    ARRIVED --> RETURNING: 지원받은 매장 부매니저의 종료 지시
    RETURNING --> RETURNED: 직원 본인의 원래 매장 복귀 확인
```

- `fromStoreId`는 직원을 보내는 매장, `toStoreId`는 지원받는 매장이다. 생성 시점에 스냅샷으로 기록한다.
- [확정] 배정 시점에 직원이 **보내는 매장에 실제 체크인한 WORKING 상태**여야 한다.
- [확정] 같은 직원이 서로 다른 요청에 중복 활성 배정될 수 없다.
- `UNIQUE(support_request_id,user_id)`는 **같은 요청 내 중복만** 막고, 서로 다른 두 요청의 중복 배정은 막지 못한다.
- [권장] 트랜잭션에서 지원 요청 행 및 대상 User 행을 잠그고 활성 배정 검사 + 생성. 여러 직원이면 **id 오름차순**으로 잠근다.
- [확정] 배정된 직원이 도착을 직접 확인, 받는 매장 부매니저가 지원 종료를 지시, 직원이 원 매장 복귀를 직접 확인한다.
- [확정] RETURNING 단계에서 원 매장 인원으로 먼저 계산하면 안 된다.

## 5. CurrentWorkStatus 도메인 서비스

```java
public record CurrentWorkStatus(
    Long userId,
    WorkLocationStatus status, // OFF_DUTY, WORKING, MOVING, RETURNING
    Long currentStoreId        // WORKING 상태에만 존재
) {}
```

| 근무 상태 | 활성 배정 상태 | 계산 결과 |
|---|---|---|
| 체크인 없음 또는 체크아웃 완료 | 없음 | OFF_DUTY / store=null |
| 체크인 중 | 없음, RETURNED, CANCELLED | WORKING / WorkSchedule.storeId |
| 체크인 중 | ASSIGNED | MOVING / store=null |
| 체크인 중 | ARRIVED | WORKING / StaffAssignment.toStoreId |
| 체크인 중 | RETURNING | RETURNING / store=null |

이 로직을 `AttendanceService`, `StockFetchService`, `SupportService`, `NotificationRecipientResolver`에서 중복 작성하지 말고 `CurrentWorkStatusService`로 일원화한다. DB 상태의 시점 일관성이 필요한 명령에서는 같은 잠금·트랜잭션 안에서 조회한다. 화면용 GET의 즉시 계산과 업무 명령의 원자적 자격 검사는 책임이 다르다.

**구현(2026-12-10):** `staffing.application.CurrentWorkStatusService.current(userId)`는 내부 공통 조회 서비스다. ACTIVE 사용자만 판정하며 `closedAt IS NULL`인 Attendance와 일정 매장을 한 쿼리로 조회한다. 없으면 OFF_DUTY/null, 하나면 WORKING/일정 매장, 둘 이상이면 ATTENDANCE_INVALID_STATE다. 소속 매장·예정 출퇴근 시각·날짜 경과·매장 비활성 여부로 실제 근무를 임의 종료하지 않는다. 운영 승인 종료도 closedAt으로 OFF_DUTY에 반영한다. 지원 배정이 없어 MOVING/RETURNING은 아직 반환하지 않으며 새 HTTP API는 추가하지 않는다. 명령은 currentForUpdate(userId)를 사용한다. 이 메서드는 기존 트랜잭션을 요구하며 User 행 잠금과 미종료 근무의 최신 잠금 읽기로 수락·체크아웃 경합을 직렬화한다.

## 6. 상품 및 재고 확인 모델

### Product / ProductVariant

- Product는 매장과 무관한 공통 상품 마스터. 이름·분류·활성 여부 등을 관리한다.
- ProductVariant는 상품의 사이즈·색상 등 판매/확인 옵션을 나타낸다. SKU 고유 제약.
- 동일 상품 옵션은 여러 위치에 저장될 수 있고, 동일 위치에도 여러 옵션이 존재한다.
- 공통 마스터 변경은 ACTIVE MANAGER 전용이며, ACTIVE 직원은 전 매장 공통 카탈로그를 조회한다.
- 상품 생성 시 첫 옵션을 반드시 함께 생성한다. 부채처럼 색상·사이즈가 없는 상품은 두 속성이 null인 SKU 옵션으로 표현한다. 한 속성만 있는 옵션도 허용한다.
- SKU는 strip + Locale.ROOT 대문자로 정규화하며 생성 이후 변경·비활성 SKU 재사용을 금지한다. 사이즈·색상 조합 자체의 유일성은 강제하지 않는다.
- 부모 비활성화는 자식 active를 보존한다. 사용 가능 여부는 product.active && variant.active이며 기본 조회는 활성만 반환한다. 비활성 포함 조회는 MANAGER만 가능하다.
- 상품·첫 옵션은 원자적으로 저장한다. 변경 시 Product → ProductVariant 잠금 순서를 지키며 비활성 부모에 옵션 추가는 금지한다.

### StorageLocation

- `INTERNAL`: 소유 매장 storeId 필수. 등록·활성화는 활성 매장만 허용한다.
- `SHARED_EXTERNAL`: 공용 물리 창고이며 storeId=null. V11이 **외부창고**, **143**을 공용 행으로 각각 한 번 생성한다. 매장별로 복제하지 않는다.
- 현재 구현은 계층 없는 평면 위치다. parentId·선반 계층·상위/말단 구분은 도입하지 않는다.
- ACTIVE MANAGER만 등록·이름/활성 상태 수정. ACTIVE 직원은 소속 매장과 무관하게 조회한다. 기본 조회는 위치 자체 active=true, includeInactive=true는 MANAGER 전용이다.
- 유형·소속 매장은 생성 후 변경하지 않는다. 삭제 API 없이 비활성화로 식별자를 보존한다. 내부 위치는 Store → StorageLocation, 공용 위치는 StorageLocation 순서로 비관적 잠금을 사용한다.
- 매장 비활성화는 위치 자체 active를 일괄 변경하지 않는다. 비활성 매장의 위치도 이름 변경+비활성화는 가능하나 active=true 수정은 금지한다. 향후 재고 명령은 매장 자격도 별도로 검사한다.
- 이름은 strip 후 1~120자. 같은 매장 내부 또는 공용 범위 내 이름 중복은 비활성 행까지 포함해 금지한다. 서로 다른 매장에서는 같은 이름을 쓸 수 있다. 이름 변경 후 기존 이름을 별도로 예약하지 않는다.

### StockRecord — 마지막 확인 스냅샷

- 키: `(productVariantId, storageLocationId) UNIQUE`.
- `lastVerifiedQuantity NULL`이면 확인 기록이 없다는 의미, `0`이면 확인 후 0개.
- `lastVerifiedAt`, `lastVerifiedBy`(및 권장 `lastVerificationId`)를 함께 보존한다.
- StockRecord는 **POS 가용 수량이 아니며 판매 수량 자동 차감 대상도 아니다**.
- 직원이 StockRecord를 직접 PUT/PATCH하는 공개 API는 두지 않는다.

**구현(2026-12-10):** V12로 StockRecord 테이블과 JPA 매핑을 추가했다. 수량/확인 시각/확인자는 모두 NULL 또는 모두 NOT NULL이며 음수 수량·음수 version은 DB CHECK로 거부한다. 조회는 활성 위치를 기준으로 LEFT JOIN하여 미생성 행도 미확인 DTO로 반환하며 DB 행을 만들지 않는다. V13에서 직접 확인 및 가져오기 출발의 확인 이력·수량 갱신 명령을 추가했다.

### StockFetchRequest — 공용 창고 상품 가져오기

확정 변경(2026-12-10): 단순 재고 확인 요청을 대체한다. 내부 창고 가져오기와 매장 간 상품 이동은 범위에서 제외한다. 출발지는 SHARED_EXTERNAL만, 도착 매장은 생성 당시 요청자의 현재 근무 매장으로 서버가 고정한다.

```mermaid
stateDiagram-v2
    [*] --> REQUESTED
    REQUESTED --> ACCEPTED: 요청 매장 현재 근무 직원 한 명 수락
    ACCEPTED --> IN_TRANSIT: 확보 수량·창고 잔여 확인 수량 기록 후 출발
    ACCEPTED --> UNAVAILABLE: 확보 수량 0으로 종료
    IN_TRANSIT --> COMPLETED: 수락한 직원 본인이 전달 완료
```

- requestedQuantity는 1 이상이며 불변이다. actualQuantity는 확보 시 입력하고 0~요청 수량이다. 일부만 확보해도 전달 후 종료하며 부족분에 대한 후속 요청을 자동 생성하지 않는다.
- 수락·확보·완료 시 ACTIVE/WORKING 및 요청 당시 도착 매장 일치를 서버에서 재검증한다. MANAGER나 요청자도 수락자 대신 완료할 수 없다. 이전의 ‘요청 매장 직원 누구나 수령 확인’ 정책은 폐기한다.
- ACCEPTED/IN_TRANSIT 수락자는 직원 체크아웃과 부매니저의 운영 종료 모두 차단한다. 완료 또는 확보 불가 종료 후 해제한다. User 행 잠금을 수락·완료·근무 종료가 공유한다.
- 출발 기록은 실제 가져오는 수량과 창고의 실제 잔여 확인 수량을 구분한다. 재고를 예약하거나 마지막 확인값에서 요청 수량을 자동 차감하지 않는다. 전달 완료 때도 내부 창고 수량을 자동 증가시키지 않는다.
- 수락 후 상품/위치가 비활성화돼도 이미 시작한 업무는 확보·완료할 수 있다. 신규 요청/수락은 활성 마스터·활성 요청 매장만 허용한다.
- 같은 담당자의 동일 확보 본문 재전송과 완료 재전송은 추가 이력 없이 현재 결과를 반환한다. 다른 확보 내용으로 덮어쓰기·재배정·취소는 이번 범위에 없다. 생성 재시도는 새 요청이므로 자동 재전송하지 않는다.

### StockVerification — 직접 확인한 수량의 불변 이력

- 단순 확인 요청 없이도 직원이 수량을 직접 기록한다. verifiedQuantity>=0이며 시각·확인자는 서버 Clock/인증 사용자로 기록한다. 클라이언트는 다른 사람이나 시각을 지정할 수 없다.
- 현재 WORKING 직원은 자신의 현재 근무 매장 내부 위치 및 공용 위치를 확인할 수 있다. 소속 매장으로 권한을 대신하지 않는다.
- stockFetchRequestId는 선택이며 값이 있으면 UNIQUE다. 가져오기 출발 때 창고 잔여 수량 확인과 연계하며, 직접 확인은 NULL이다.
- 동일 트랜잭션에서 확인 이력과 마지막 확인값을 저장한다. 가져오기 출발이면 요청 상태/실제 수량도 함께 변경한다. 실패하면 전부 롤백한다.
- User/근무 → Store(신규 요청·직접 확인) → Product → Variant → Location → Record 순서의 잠금을 사용한다. 가져오기 상태 전이는 근무 읽기 후 Request를 먼저 잠근다. 동일 옵션 확인 쓰기의 Product/Variant 잠금이 최초 StockRecord INSERT도 직렬화한다.
- 최신값은 서버 처리 순서이며 과거 이력은 덮어쓰지 않는다. 조회만 할 때는 기존처럼 누락 레코드를 null로 합성한다.

## 7. 알림·푸시·전송 작업

### Notification

- 수신자 `recipientId`, `type`, `title`, `body`, `targetType`, `targetId`, `createdAt`, `readAt`.
- 한 사용자에게 수신된 알림은 알림함에 남는다. `readAt!=null`은 **읽음**이지 수락/완료가 아니다.
- [권장] `eventKey` UNIQUE로 업무 이벤트 재처리 시 사용자별 중복 알림 생성 억제.

### PushSubscription

- 사용자와 기기의 Web Push 구독 연결: endpoint, p256dh, auth, 활성 여부, 등록/마지막 사용 시각.
- 한 사용자가 여러 기기에 등록 가능. 사용자 간 endpoint 임의 이전 금지.
- endpoint·키는 민감 정보이므로 평문 로그·응답에 포함하지 않는다. DB 암호화/접근 제한은 운영 환경에서 검토한다.

### NotificationDelivery

- Notification × PushSubscription별 하나의 전송 작업. `UNIQUE(notification_id,subscription_id)`.
- 상태 `PENDING → PROCESSING → SENT`, 실패 시 `PENDING` 재예약 또는 최종 `FAILED`.
- `attemptCount`, `nextAttemptAt`, `lockedUntil`, [권장] `claimToken`으로 Worker 중복 실행/오래된 Worker의 상태 덮어쓰기 방지.
- 외부 푸시 서비스가 요청을 수락해도 **단말 도착·실제 표시·사용자 읽음을 뜻하지 않는다**.
- 네트워크 타임아웃 시 중복 푸시 가능성이 있으므로 `Notification.id`를 통한 표시 중복 완화가 필요하다.
- [확정] 비즈니스 변경과 알림/전송 작업 저장은 MySQL 안에서 원자적으로 처리한다. 커밋 뒤 별도 Worker가 외부 푸시 서비스 호출. 외부 서비스 실패로 이미 커밋된 업무를 롤백하지 않는다.
- [미결] 장기 보존/정리, 미수락 에스컬레이션 임계시간, 푸시 중복 표시 정책의 최종값.

## 8. 트랜잭션·잠금 매트릭스

| 명령 | 잠글 대상 또는 원자 조건 | 불변 조건 |
|---|---|---|
| 일정 등록/수정 | 같은 직원 User 잠금 + 근무일 유일성 | 직원별 같은 근무일 활성 일정 1개 |
| 체크인/체크아웃 | 직원 User 잠금 + 해당 Attendance 상태 검사 | 직원당 활성 출근 최대 1개, 지원 중 체크아웃 불가 |
| 지원 요청 응답 | `UPDATE ... WHERE status='REQUESTED'` | 승인/거절 둘 중 하나만 성공 |
| 직원 다중 배정 | SupportRequest 잠금 → User ID 오름차순 잠금 → 활성 배정 검사 | 요청 정원과 직원 중복 활성 배정 차단 |
| 도착/복귀 | User + StaffAssignment 상태 검증 후 전이 | 실제 근무 위치 계산 일관성 |
| 가져오기 요청 수락 | User/현재 근무 잠금 읽기 → StockFetchRequest 행 잠금 | 담당 직원 하나만 수락 |
| 가져오기 출발 | 요청 잠금 → Product/Variant/Location → 이력 UNIQUE → Record | 실제 수량/잔여 확인 이력/최신값 원자성 |
| 가져오기 완료 | 수락자 User/현재 근무 → 요청 잠금 | 수락자 본인만 완료, 최초 완료 시각 보존 |
| 푸시 발송 | 짧은 DB 트랜잭션에서 Delivery 선점 → 잠금 해제 → 외부 호출 | 다중 Worker 중복 선점 억제, 장애 후 복구 |

**잠금 순서의 일관성:** 요청에서 사용하는 User와 SupportRequest 잠금 순서는 API 전체에서 통일해야 한다. 특히 체크아웃, 지원 배정, 재고 수락 등 **현재 근무 자격이 변하는 명령** 사이의 경쟁을 통합 테스트한다. 비관적 잠금이 데드락을 완전히 제거하는 것은 아니다.

## 9. 도메인 이벤트와 알림 수신자

| 이벤트 | 수신자 | 발송 기준 |
|---|---|---|
| STOCK_FETCH_REQUESTED | destinationStoreId에 현재 WORKING 직원 | 요청 생성 당시 수신자 선택, 실제 푸시 직전 유효성 검증 |
| STOCK_FETCH_ACCEPTED / COMPLETED | 요청자 | 요청/완료 이벤트별 개별 알림 |
| STOCK_FETCH_ESCALATED | 담당 매장 부매니저 | 설정 시간 미수락 + 중복 통지 방지 |
| SUPPORT_REQUESTED | targetStoreId 부매니저 | 지원 요청 생성 |
| SUPPORT_APPROVED / REJECTED | 요청자 | 승인/거절 |
| SUPPORT_ASSIGNED | 배정 직원 | 실제 지원 배정 |
| SUPPORT_ARRIVED | 지원받는 매장 부매니저 | 도착 확인 |
| SUPPORT_RETURN_REQUESTED | 배정 직원 | 지원 종료·복귀 지시 |
| SUPPORT_RETURNED | 보내는 매장 부매니저 | 복귀 확인 |
| CHECKOUT_NOTICE | 지정된 직원 | 현장 퇴근 안내 |
| ATTENDANCE_APPROVED | 해당 직원 | 승인 후 확인 |

SSE는 단순한 변경 이벤트를 보내며 실제 업무 상태는 REST 재조회한다. 앱이 종료된 후에는 Web Push만 지원 환경에서 작동하며 **전달·표시 보장은 하지 않는다**.

## 10. 테스트로 증명해야 하는 규칙

1. 경기일 `endAt=null`을 허용하고 한 근무일의 중복 일정 생성은 거부한다.
2. 체크인/체크아웃 실제 시각이 승인 시각/운영 기록으로 덮이지 않는다.
3. 동일 요청에 다수 직원이 수락하면 한 명만 REQUESTED에서 ACCEPTED로 전이한다.
4. 서로 다른 지원 요청에서 같은 직원을 동시에 배정해도 활성 배정은 하나다.
5. 지원 매장 도착·이동·복귀·체크아웃의 현재 근무 위치가 각 순간에 정확하다.
6. 공용 창고는 매장별 사본을 만들지 않는다. 0과 null을 구분한다.
7. 재고 완료 중 한 SQL이 실패하면 확인 이력·마지막 확인값·상태·알림이 모두 롤백된다.
8. Redis/푸시 장애와 MySQL 업무 처리의 장애 범위가 분리된다.
9. 다른 매장 부매니저가 승인·배정·퇴근 안내를 우회할 수 없다.

추가 구현·테스트 순서는 [07-development-plan.md](07-development-plan.md)를 참고한다.
