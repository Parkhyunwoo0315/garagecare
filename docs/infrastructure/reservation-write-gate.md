# 예약 쓰기 차단과 백업 가능 판정

> Version: 1.0.1  
> Status: Draft  
> Last Updated: 2027-01-01

---

## 적용 범위

단일 Linux 호스트에서 같은 로컬 상태 디렉터리를 공유하는 앱을 대상으로 한다. 고객 예약 생성·취소, 관리자 확정·완료·취소를 포함해 두 예약 경로의 쓰기 요청을 로그인 및 관리자 권한 검사 뒤에 판정한다. GET·HEAD·OPTIONS 요청과 health는 계속 처리한다. 현재 다섯 핸들러는 동기식이며 서비스의 트랜잭션은 컨트롤러 반환 전에 커밋 또는 롤백된다. 비동기 핸들러·배치·직접 SQL 등 새로운 쓰기 진입점은 별도 통제가 필요하다.

## 설정과 권한

prod 프로필의 기본 경로는 `/run/garagecare-reservation-gate`다. prod에서 상태 파일 누락·읽기 오류·유효하지 않은 상태는 쓰기 거절(503)로 처리한다. 기존 로컬·테스트 프로필은 디렉터리를 지정할 때 활성화된다. Docker에서는 운영자 소유의 지속되는 호스트 디렉터리를 `compose.reservation-gate.yaml`로 읽기 전용 바인드 마운트한다. 컨테이너를 교체할 때도 같은 호스트 경로와 설정을 사용한다. 앱에 운영자 제어 HTTP 경로는 없다.

## 운영자 명령

로컬 실습에서 새 상태 디렉터리를 생성하는 예다. 운영자는 신뢰할 수 있는 상위 디렉터리를 소유해야 한다. 상태 파일과 lock 파일은 운영 도중 삭제·교체하지 않는다. 상태 전환은 스크립트로만 수행한다.

```bash
export GATE_HOST_DIR="$(mktemp -d)/gate"
python3 scripts/reservation-gate.py "$GATE_HOST_DIR" init
python3 scripts/reservation-gate.py "$GATE_HOST_DIR" open
python3 scripts/reservation-gate.py "$GATE_HOST_DIR" close --timeout 30
python3 scripts/reservation-gate.py "$GATE_HOST_DIR" status
```

| 출력 | 처리 |
| --- | --- |
| OPEN | 새 예약 쓰기 허용 |
| CLOSED / DRAINING | 새 쓰기 거절. 이미 허용한 요청이 남았다. 백업 대기. close 시간 초과 시 종료 코드 2이며 차단을 유지한다. |
| CLOSED / DRAINED | 잠금이 해제돼 모든 참여 앱의 진행 중 쓰기가 완료됐다. 대상 앱의 게이트 활성화·마운트와 직접 POST 503을 확인한 뒤 백업한다. |

최초 진입 요청이 공유 파일 잠금을 잡은 뒤 상태를 읽고, 마지막 요청의 MVC 완료 시점에 잠금을 푼다. 운영 스크립트는 CLOSED를 원자적으로 게시한 뒤 같은 파일에 배타적 POSIX 잠금을 확보해 완료 여부를 확인한다. 운영자 명령은 별도 잠금으로 직렬화된다. 백업 중에는 CLOSED를 유지하며 복구 지점 검증 후 운영자가 명시적으로 open한다.

## 호환성과 검증

이 기능이 있는 앱은 같은 디렉터리로 재기동하면 CLOSED를 계속 적용한다. 기존 서울 이미지와 #91 후보 이미지는 이 프로토콜에 참여하지 않는다. 이전 이미지에 트래픽이 도달할 수 있는 최초 도입·롤백에서는 별도 외부 차단을 먼저 확보하고, 8080 직접 경로와 진행 중 쓰기를 통제한 뒤 전환해야 한다. 기존 이미지 기동 중이라면 스크립트의 DRAINED만으로 백업 가능 판정을 내릴 수 없다.

### 직접 포트 검증 결과

**PASS.** 커밋 `b24c371`에서 PostgreSQL 17.11에 Flyway V3를 적용한 뒤, 프록시 없이 앱 포트로 요청해 차단·백업·재개를 검증했다. [GitHub Actions 실행 요약: direct-http](https://github.com/Parkhyunwoo0315/garagecare/actions/runs/52528673689#summary-162516177429)

| 검증 항목 | 실행 결과 |
| --- | --- |
| 차단 중 쓰기와 조회 | 고객 예약 신청·취소와 관리자 확정·완료·취소 모두 HTTP 503. 고객의 예약 #1 상세와 관리자의 예약 #2 상세는 각각 HTTP 200. |
| 진행 중 요청과 백업 | 차단 직전에 접수한 예약 #2가 DB 잠금을 기다리는 동안 `close`는 `CLOSED / DRAINING`을 반환했다. 요청 완료 후 `CLOSED / DRAINED`를 확인하고 백업했다. 별도 DB로 복원한 예약 및 정비 항목 연결 행이 #2를 포함해 원본과 일치했다. |
| 재기동과 재개 | 같은 상태 디렉터리로 컨테이너를 재생성한 뒤에도 신규 신청은 HTTP 503이었고 차단 중 시도한 슬롯의 저장 건수는 0건이었다. `open` 후 예약 #3이 생성됐고 고객 상세 조회는 HTTP 200이었다. |

[앞선 운영 경로 점검](./seoul-reservation-cutover-readiness.md)
