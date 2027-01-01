# Flyway migrations

`V1__create_stores.sql`은 stores, `V2__create_users.sql`은 users를 생성한다. V3은 초기 관리자 생성 잠금/완료 기록용 manager_bootstrap 운영 테이블을 생성한다. V4는 users.rejection_reason VARCHAR(500) NULL을 추가한다. V5는 Refresh 회전/로그아웃 및 Access 즉시 차단에 사용하는 auth_sessions를 생성한다. V6는 work_schedules와 체크인 가드/후속 출퇴근 구현용 attendances를 생성한다. V7는 인정 출근 시각을 backfill하고 체크아웃 멱등 결과 테이블을 생성한다. V8는 운영 종료 출처/시각을 추가하고 직원 체크아웃 없는 승인 상태도 허용한다. V9는 30분 단위 퇴근 안내와 최초 확인 이력용 checkout_notices를 생성한다. V10은 공통 products/product_variants와 고유 SKU·외래 키·목록 인덱스를 생성한다. 이후 창고·재고 도입 범위는 다음 문단을 따른다.
V11은 내부/공용 보관 위치와 외부창고·143 공용 시드를 추가한다. V12는 옵션·위치별 마지막 확인값 stock_records와 UNIQUE/FK/CHECK를 추가한다. 수량 입력·확인 이력·재고 요청 테이블은 후속이며 V12는 기존 데이터의 수정이나 재고 행 사전 생성을 수행하지 않는다.
V1은 로컬 MySQL과 별도 Testcontainers MySQL에서 적용/재실행 검증을 완료했다.
이후 ERD의 FK 의존 순서에 따라 기능 단위로 버전을 올린다.
이미 적용된 마이그레이션은 수정하지 않고 새 버전으로 변경한다.

- Boot 관리 버전의 Flyway Starter + `flyway-mysql`을 사용한다.
- 기본 경로: `classpath:db/migration`.
- `baseline-on-migrate=false`: 이력이 없는 기존 비어 있지 않은 DB는 자동 채택하지 않는다.
  기존 스키마/데이터와 이력을 검토한 후 도입 절차를 별도로 결정한다.
- `clean-disabled=true`: Flyway clean을 허용하지 않는다.
- `validate-on-migrate=true`: 적용된 SQL의 체크섬 등을 검증한다.
- JPA `ddl-auto=validate`와 `hibernate.jdbc.time_zone=UTC`를 사용한다.
  `create`, `create-drop`, `update`는 사용하지 않는다.

공통 예외 테스트는 MySQL/Redis에 접속하지 않는다. StorePersistenceTests는 기존 DB/볼륨과
분리된 Testcontainers MySQL 8.4에서 마이그레이션/Repository를 검증한다. UserPersistenceTests도 별도 MySQL에서 User 제약과 V1→V2 업그레이드 및 재실행 시 데이터 보존을 검증한다.
재실행 시 커밋된 행 보존, 기존 비어 있지 않은 DB의 자동 채택 거부, 체크섬 변경 감지도 확인한다.
테스트 전용 변조 SQL은 `src/test/resources/db/tampered-migration`에 있으며 validate에만 사용한다.
기존 데이터나 Docker Volume을 삭제해 초기화하지 않는다.

V13은 단순 재고 확인 요청 대신 공용 창고 상품 가져오기 stock_fetch_requests와 불변 수량 확인 이력 stock_verifications를 추가한다. V12 StockRecord는 그대로 보존하며 출발의 실제/잔여 수량·이력·최신값을 원자적으로 갱신한다. 수령 확인 대신 수락자 본인 완료를 사용한다. V1~V12 SQL은 변경하지 않는다.

- V14는 현장 일반 업무, 매장 지원 요청과 배정, 창고 출발·복귀·해제 정보를 추가한다.
