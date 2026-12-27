# 서울 파일럿 운영 배포 전 점검

> Version: 1.0.0  
> Status: Draft  
> Last Updated: 2026-12-28

---

**판정: No-Go(보류).** 2026-12-28 KST 점검에서 운영 앱 상태, 후보 이미지 확보, 롤백 보관본, 예약 스키마의 마이그레이션 시작 조건과 RDS 복구 지점을 확인했다. 운영자가 제시한 기준은 예약 유실 0건과 허용 시간 5분이다. 5분은 잠정적으로 예약 서비스 중단부터 정상 재개까지로 해석한다. 운영 Compose 파일의 서비스 조회는 통과했다. 접수된 예약 보존과 5분 내 서비스 재개를 함께 확인한 뒤 배포 여부를 재판정한다.

## 앱과 이미지

| 점검 대상 | 확인 결과 |
| --- | --- |
| 서울 운영 앱 | 02:38:03 KST에 x86_64 호스트의 garagecare-app이 healthy, health 응답 UP |
| 현재 이미지 및 롤백 기준 | linux/amd64, `sha256:5bce46fc413f8e25f444ebc65b49c8ff0b2dc7cbbc00b8ee20e210542b03a57b`. 실행 중인 컨테이너와 #93 보관본의 이미지 ID 일치 |
| 외부 보관본 | 릴리스 `rollback-20261225-110741`의 rollback.tar.gz를 Mac에서 SHA-256 대조해 OK. 기대값 `89969329aeb379ad5ac81baf22f727ec2b88b38937549aa1f78220b5bf3c3256` |
| 후보 고정 참조 | `ghcr.io/parkhyunwoo0315/garagecare@sha256:c9dd003a207fa79465b17555c348f31760b873f8d8722647a9c720e86ddc52da` |
| 서울에서 받은 후보 | 최초 pull은 unauthorized. GHCR 로그인 후 같은 digest로 pull 성공. linux/amd64, revision `bd42cbebf236be8918b6e2a48623907ab38dbbc0`, 로컬 이미지 ID `sha256:0cd157ad3def12ca47311ea6992f24c88f509e0464bfadfdd2ad58e65631c82b` |
| 운영 Compose 라벨 | 프로젝트 `garagecare`, 서비스 `app`, 작업 디렉터리 `/home/ec2-user/garagecare`, 파일 `/home/ec2-user/garagecare/compose.prod.yaml` |

## 데이터베이스와 복구 지점

- 2026-12-27 17:58:16 UTC(12-28 02:58:16 KST)에 서울 RDS garagecare(PostgreSQL 17.6)를 읽기 전용 트랜잭션으로 조회하고 COMMIT까지 완료했다.
- public.reservations에는 id, reservation_date, reservation_time, status, member_id, vehicle_id 여섯 열이 모두 NOT NULL로 존재했다. 기본 키, 회원·차량 외래 키, 상태 CHECK를 확인했다.
- Flyway 이력 테이블 검색 결과 0건. 예약 테이블에는 기본 키와 회원·날짜·시간 인덱스만 존재했다. V2 부분 고유 인덱스와 V3 request_note 열은 없었고, 취소를 제외한 차량별 중복 예약 슬롯은 0건이었다. 점검한 예약 객체는 #85 리허설의 마이그레이션 전 상태와 일치한다.
- 자동 백업 보존 기간 1일. 콘솔 표시 기준 복구 가능 범위는 2026-12-27 02:55 ~ 12-28 02:55 KST. 시스템 스냅샷 3개 모두 available·완료. 최신 스냅샷은 `rds:garagecare-prod-db-2026-12-27-17-48`, 생성 시각 12-28 02:48:07 KST.
- 03:04:59 KST 캡처 기준 최신 복구 가능 시간과 약 10분 차이가 있었다. 복구 시 해당 시점 이후 쓰기 내역이 빠질 수 있다. 실제 배포 직전에는 복구 지점과 허용 범위를 다시 비교한다.

## 추가 점검과 남은 조건

- 서울에서 `sudo docker compose -p garagecare -f compose.prod.yaml config --services` 실행 시 Docker가 `unknown shorthand flag: 'p' in -p`와 최상위 도움말을 반환했다. sudo 환경에서 Compose가 인식되지 않아 운영 파일 검증까지 도달하지 못했다. 같은 디렉터리에서 `ec2-user`로 실행한 `docker compose version`은 `v5.5.1`, `docker compose -p garagecare -f compose.prod.yaml config --services`는 `app`을 반환했다. 이 결과로 운영 파일과 서비스 이름을 확인했다. 같은 계정으로 sudo 없이 `docker compose -p garagecare -f compose.prod.yaml ps app`을 실행해 Docker 데몬 조회까지 확인했다. 서비스 `app`의 컨테이너는 `garagecare-app`, 이미지는 `garagecare:prod`, 상태는 `Up 3 months (healthy)`였고 호스트 8080 포트가 컨테이너 8080 포트에 연결돼 있었다.
- 예약 유실 허용치는 0건이다. 최신 복구 가능 시각이 몇 분 전이라는 사실만으로 그 이후 접수된 예약까지 복원할 수 있다고 판정할 수 없다. 계획 배포에서는 예약 생성·변경을 일시 중지하고 진행 중 쓰기의 완료를 확인한 뒤 마지막 커밋까지 포함하는 복구 지점을 확보한다. 재개 전 예약·정비 항목 연결을 기준 데이터와 대조한다.
- 5분을 서비스 중단 허용 시간으로 적용할 경우, 예약 쓰기 중지부터 고객이 다시 예약할 수 있을 때까지를 측정한다. 복구 지점 확보, 전환 및 실패 시 앱 복귀에 필요한 시간을 포함한다. #95는 V3에서의 앱 호환성을 입증했다. 현재 자료에는 DB 복구까지 포함해 5분 내 재개를 입증하는 측정값이 없다.

## 다음 배포의 진행·중단 기준

1. 운영 Compose 파일의 유효성과 app 서비스 존재를 확인한다. 운영 파일 위에 후보 digest를 지정한 배포용 override를 적용해 최종 이미지 참조를 확인한다. baseline 전에 운영 스키마가 합의한 V1 기준과 일치하는지 점검하고 복구 지점과 중복 슬롯을 재확인한다.
2. Go 승인 후 별도 배포 작업에서 예약 쓰기를 통제하고 #85 순서로 V1 baseline, V2·V3 migrate, validate를 실행한다. 중복 슬롯이나 이력 불일치, 마이그레이션 오류가 있으면 앱 교체를 중단하고 DB 상태를 확인한다.
3. 검증된 Compose 프로젝트·서비스에서 빌드 없이 후보를 기동한다. 컨테이너의 실제 이미지 ID를 서울에서 확인한 후보 로컬 ID와 비교하고 health 및 고객 예약 상세를 확인한다.
4. V3 적용 후 후보 앱 기동이나 조회가 실패하면 V3를 유지하고 앱을 위 롤백 이미지 ID로 복귀시킨 뒤 health와 예약 조회를 재확인한다. DB 손상이나 데이터 복원이 필요한 경우에는 복구 목표 시각과 이후 쓰기 손실을 검토하고 별도 복원·전환을 결정한다.

[Flyway 리허설](../database/flyway-migration-rehearsal.md) · [서울 이미지 복원](./production-rollback-image-recovery.md) · [앱 교체 및 롤백 리허설](./pilot-amd64-deployment-rollback-rehearsal.md)
