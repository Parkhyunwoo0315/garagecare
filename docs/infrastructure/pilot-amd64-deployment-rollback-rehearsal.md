# 서울 파일럿 후보 배포 및 운영 이미지 롤백 통합 리허설

> Version: 1.0.0  
> Status: Draft  
> Last Updated: 2026-12-25

---

**판정: 통합 리허설 통과.** 후보 앱에서 고객이 신청한 예약 #3을 서울 이미지로 롤백한 뒤에도 조회했다. 롤백 직전과 직후의 예약 2건, 정비 항목 연결 2건, Flyway 이력 3건이 일치했다.

## 목적과 환경

서울에서 보관한 앱 이미지로 기존 예약 A를 조회하고, 후보 이미지에서 고객이 예약 B를 신청한 뒤 서울 이미지로 되돌렸을 때 두 예약을 다시 조회할 수 있는지 확인한다. GitHub Actions의 x86_64 러너에서 같은 PostgreSQL 17.11 컨테이너와 Flyway V3 스키마를 세 앱 기동에 걸쳐 사용한다. 데이터는 러너에서 만든 테스트 데이터다.

| 검증 대상 | 고정 참조 |
| --- | --- |
| 서울 이미지 | `sha256:5bce46fc413f8e25f444ebc65b49c8ff0b2dc7cbbc00b8ee20e210542b03a57b` |
| 보관 릴리스 | [rollback-20261225-110741](https://github.com/Parkhyunwoo0315/garagecare-rollback-archive/releases/tag/rollback-20261225-110741) |
| 보관 파일 SHA-256 | `89969329aeb379ad5ac81baf22f727ec2b88b38937549aa1f78220b5bf3c3256` |
| 후보 이미지 | `ghcr.io/parkhyunwoo0315/garagecare@sha256:c9dd003a207fa79465b17555c348f31760b873f8d8722647a9c720e86ddc52da` |
| 후보 소스 커밋 | `bd42cbebf236be8918b6e2a48623907ab38dbbc0` |
| 재실행 | [비공개 저장소의 통합 리허설 워크플로](https://github.com/Parkhyunwoo0315/garagecare-rollback-archive/actions/workflows/pilot-amd64-deployment-rollback.yml)에서 main을 선택해 수동 실행 |

## 앱 교체와 HTTP 검증

| 순서 | 작업 | 관측 결과 |
| --- | --- | --- |
| 1. 서울 이미지 복원 | 비공개 릴리스에서 받은 파일의 체크섬을 검사하고 Docker에 로드했다. | `rollback.tar.gz: OK`. 로드된 이미지 ID가 서울 원본과 일치했고 플랫폼은 `linux/amd64`였다. |
| 2. 서울 이미지 기동 | 앱의 상태를 확인하고 테스트 고객으로 로그인해 기존 예약 A를 열었다. | health `UP`. `GET /reservations/2`가 HTTP 200을 반환했고 차량·일시·대기 상태가 일치했다. |
| 3. 후보 이미지로 교체 | 후보 앱의 health와 예약 A를 확인한 뒤 고객 세션으로 `POST /reservations`를 호출했다. | health `UP`, A 상세 HTTP 200. 신청 응답은 HTTP 302였고 이동 대상 `/reservations/3`에서 예약 B의 ID를 확인했다. |
| 4. 후보에서 요청사항 조회 | 고객으로 `/reservations/3`, 관리자로 `/admin/reservations/3`을 열었다. | 두 상세 화면 모두 HTTP 200. 차량·일시·대기 상태와 요청사항 `파일럿 롤백 검증 - 브레이크 소음`이 일치했다. |
| 5. 서울 이미지로 롤백 | 앱 컨테이너를 서울 원본 ID로 다시 기동하고 고객 세션을 새로 열었다. | health `UP`. `/reservations/2`와 `/reservations/3` 모두 HTTP 200이었고 각 상세의 차량·일시·대기 상태가 일치했다. 요청사항 보존 여부는 아래 DB 비교로 확인했다. |

## 롤백 전후 데이터 비교

비교 기준은 후보 앱에서 예약 B 생성과 상세 조회를 마친 시점이다. 서울 이미지로 되돌려 두 예약을 조회한 뒤 같은 쿼리를 다시 실행했다. PostgreSQL 컨테이너 ID와 시작 시각은 최초 서울 앱 기동 시점부터 롤백 후까지 동일했다.

| 예약 | ID | 회원 ID / 차량 ID | 차량번호 | 예약 일시 | 상태 | DB에 보존된 요청사항 |
| --- | --- | --- | --- | --- | --- | --- |
| A · 기존 예약 | 2 | 1 / 1 | CI-087 | 2027-01-27 23:46 | PENDING | amd64 예약 조회 검증 |
| B · 후보에서 신청 | 3 | 1 / 1 | CI-087 | 2027-01-08 10:00 | PENDING | 파일럿 롤백 검증 - 브레이크 소음 |

- **예약 행** — `reservations`에서 ID·회원·차량·날짜·시간·상태·요청사항을 비교했다. 두 행 모두 일치했다.
- **정비 항목 연결** — `reservation_items`의 연결 ID 1은 예약 #2, 연결 ID 2는 예약 #3을 가리켰다. 두 예약 모두 정비 항목 ID 1과 연결됐으며 롤백 전후 차이는 0건이었다.
- **Flyway 이력** — V1 기준점, V2 중복 활성 예약 방지, V3 요청사항 추가가 모두 성공 상태였다. 적용 순번·버전·유형·스크립트·체크섬·성공 여부가 일치했다. V2 체크섬은 `-314098007`, V3 체크섬은 `-1582165627`이었다.

이 결과는 격리된 amd64 러너와 V3 실습 DB에서 두 앱 이미지 사이의 예약 데이터 호환성을 확인한 기록이다. 같은 검증을 반복하려면 비공개 저장소에서 **Run workflow**를 선택한다. 새 예약의 일시는 러너의 UTC 날짜를 기준으로 14일 뒤 10:00이며, ID는 신청 응답의 이동 주소에서 읽는다. [통합 리허설 실행 목록](https://github.com/Parkhyunwoo0315/garagecare-rollback-archive/actions/workflows/pilot-amd64-deployment-rollback.yml)

## 관련 문서

- [파일럿 amd64 후보 이미지 검증](./pilot-amd64-release-image.md)
- [서울 운영 이미지 복원 검증](./production-rollback-image-recovery.md)
