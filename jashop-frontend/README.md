# jashop 프론트엔드

로그인하면 직원 현황을 엽니다. 일반 업무, 상품·재고, 가져오기, 매장 지원, 내 근무를 화면에서 처리합니다. 현재 위치는 직원이 등록한 업무 상태를 사용합니다.

## 로컬 개발

```sh
npm ci
npm run dev
npm run build
npm run lint
```

API 기본 주소는 http://localhost:8080입니다. 다른 주소는 VITE_API_ORIGIN으로 주입합니다. 백엔드의 허용 Origin과 현재 프론트 주소가 일치해야 합니다. 배포 시 인증 쿠키를 쓰려면 HTTPS와 동일 사이트 구성이 필요합니다.

백엔드 실행, 최초 총괄 생성, 테스트 환경은 [프로젝트 README](../README.md)를 확인하세요.
