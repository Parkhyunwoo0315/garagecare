# 파일럿 배포 전 애플리케이션 배포·롤백 리허설

> Version: 1.0.1  
> Status: Draft  
> Last Updated: 2026-09-12

---

**판정: 두 이미지 모두 V3 DB에서 기동했고, 롤백 전후 예약과 Flyway 이력이 일치했다.** 실습자는 후보에서 기존 고객 예약과 관리자 예약 상세를, 롤백 후에는 기존·신규 예약 상세를 직접 확인했다. 이 조합에서 앱 단독 롤백이 가능하다고 판정했다. 이 결과는 아래에 기록한 로컬 이미지 조합에 적용한다.

## 대상 이미지와 DB

| 역할 | Git 커밋 | 로컬 이미지 태그 |
| --- | --- | --- |
| 이전 버전 | `6eae7ab764f0b9a1878d2f33a780e76de622f4c1` | `garagecare:gc87-prev-6eae7ab764f0` |
| 배포 후보 | `bd42cbebf236be8918b6e2a48623907ab38dbbc0` | `garagecare:gc87-cand-bd42cbebf236` |

`docker image inspect`로 기록한 이미지 ID:

```text
이전  sha256:78c4c910f3b88bf23fa7dd22a74e2f589ffa56c029c7fa9fad3fb77995fd898f
후보  sha256:a4b9057470579054e2aca3eb760811f90490786ccc1c72373ddb3b5dc7832d07
```

- DB: 로컬 PostgreSQL 17.11, `garagecare-flyway-lab` 컨테이너의 `gc87_app_20261223_233923`
- 준비 순서: 빈 DB에 후보 커밋의 `garagecare-schema.sql` 적용 → Flyway 13.15.0으로 V1 baseline 등록 → V3까지 migrate → 활성 정비 항목 `브레이크 점검` 등록(ID 1)
- 앱 설정: `prod` 프로필, PostgreSQL 드라이버, Hibernate `validate`, 앱 시작 시 Flyway 비활성화
- 서비스 주소: `http://127.0.0.1:18087` · 기동 점검: `GET /actuator/health`

## 이미지 교체 및 검증 순서

다음은 준비된 이미지와 V3 DB를 사용하는 명령이다. 재실행 시 해당 실습의 DB·네트워크 이름을 지정하고 새 컨테이너 이름을 사용한다. DB 비밀번호는 로컬 실습용 값을 터미널에서 입력한다(zsh).

```bash
LAB=garagecare-flyway-lab
DB=gc87_app_20261223_233923
NET=gc87_net_20261223_233923
BASE=http://127.0.0.1:18087
PREV_IMG=garagecare:gc87-prev-6eae7ab764f0
CAND_IMG=garagecare:gc87-cand-bd42cbebf236
read -rs 'DB_PASSWORD?로컬 실습 DB 비밀번호: '; echo
export DB_PASSWORD

run_app() {
  docker run -d --name "$1" --network "$NET" \
    -p 127.0.0.1:18087:8080 \
    -e SPRING_PROFILES_ACTIVE=prod \
    -e DB_URL="jdbc:postgresql://gc87-db:5432/$DB" \
    -e DB_USERNAME=lab_user -e DB_PASSWORD \
    -e SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.postgresql.Driver \
    -e SPRING_JPA_HIBERNATE_DDL_AUTO=validate \
    -e SPRING_FLYWAY_ENABLED=false "$2"
}

snapshot() {
  docker exec -i "$LAB" psql -X -v ON_ERROR_STOP=1 -U lab_user -d "$DB" -At -F '|' <<'SQL'
SELECT id, member_id, vehicle_id, reservation_date, reservation_time,
       status, COALESCE(request_note, '<NULL>')
FROM public.reservations ORDER BY id;
SELECT installed_rank, version, type, script, checksum, success
FROM public.flyway_schema_history ORDER BY installed_rank;
SQL
}
```

실습 전용 네트워크에서 DB의 별칭은 `gc87-db`다. 각 이미지 교체 시 **직전 앱 컨테이너만 중지**한다. 기동 후 아래 명령으로 상태를 조회하고 응답이 `UP`이면 화면 검증을 진행한다.

```bash
curl -fsS "$BASE/actuator/health"
```

| 단계 | 실행·확인 방법 | 이번 실행 결과 |
| --- | --- | --- |
| 1. 이전 버전 | `run_app "$OLD_APP" "$PREV_IMG"`. 테스트 고객으로 차량과 예약 A를 등록하고 스냅샷 01 저장 | 상태 UP. 예약 A는 ID 1, PENDING |
| 2. 후보 기동 | `docker stop "$OLD_APP" && run_app "$NEW_APP" "$CAND_IMG"`. 예약 생성 전에 스냅샷 02를 01과 비교 | 상태 UP. 최초 비교에서 차이 없음 |
| 3. 후보 기능 | 같은 고객으로 예약 A 상세를 연 뒤 다른 일시에 요청사항을 포함한 예약 B 생성. 관리자 상세에서 B를 조회하고 스냅샷 03 저장 | DB에 예약 B(ID 2)와 요청사항 저장 확인. 상세 화면 확인은 아래 표 참조 |
| 4. 앱 롤백 | `docker stop "$NEW_APP" && run_app "$ROLL_APP" "$PREV_IMG"`. 같은 고객으로 두 예약 상세 조회. 스냅샷 04를 03과 비교 | 상태 UP. 예약과 Flyway 이력 차이 없음 |

위 표의 `OLD_APP`, `NEW_APP`, `ROLL_APP`은 각각 이전·후보·롤백 컨테이너 이름이다. 실제 이름은 순서대로 `gc87-before-20261223_233923`, `gc87-candidate-20261223_233923`, `gc87-rollback-20261223_233923`이었다.

## 예약 및 Flyway 비교 결과

| 예약 ID | 회원 / 차량 ID | 예약 일시 | 상태 | 요청사항 |
| --- | --- | --- | --- | --- |
| 1 (기존) | 1 / 1 | 2026-12-30 23:44 | PENDING | NULL |
| 2 (후보에서 생성) | 1 / 1 | 2027-01-27 23:46 | PENDING | GC87 롤백 검증 - 브레이크 소음 |

롤백 직전과 직후 위 두 행이 모두 일치했다. Flyway는 V1 BASELINE, V2 SQL(체크섬 `-314098007`), V3 SQL(체크섬 `-1582165627`) 모두 성공 상태였다. 적용 순번·버전·유형·스크립트명·체크섬·성공 여부를 함께 비교했다.

```bash
# 각 단계에서 snapshot > "$OUT/파일명"으로 기록한 결과를 비교한다.
diff -u "$OUT/01-before-candidate.txt" "$OUT/02-candidate-start.txt"
diff -u "$OUT/03-before-rollback.txt" "$OUT/04-after-rollback.txt"
```

첫 번째 비교의 성공은 터미널 로그에 남아 있다. 이후 함수 이름을 `c87_snapshot`으로 잘못 입력하면서 출력 리다이렉션이 02 파일을 0바이트로 덮어썼다. 현재 02 파일로 첫 비교를 재현할 수 없다. 두 번째 비교는 보관된 03·04 파일로도 차이가 없음을 확인했다.

## 화면 확인 및 최종 판정 기준

| 확인할 화면 | 확인할 값 | 증빙 상태 |
| --- | --- | --- |
| 후보 · 고객 예약 상세 | 기존 예약 #1의 일시와 상태 | 실습자 직접 확인 |
| 후보 · 관리자 예약 상세 | 예약 #2와 요청사항 전문 | 실습자 직접 확인. 역할 변경 시도는 별도 기록 참조 |
| 롤백 · 고객 예약 상세 | 같은 고객이 #1과 #2를 각각 열고 일시·상태 확인 | 실습자 직접 확인 |

화면 결과는 실습자의 직접 확인을 근거로 기록했다. 첨부 로그에서 관리자 역할 변경 시도는 `UPDATE 0`으로 끝났으므로 해당 명령으로 권한이 부여됐다는 증거로 사용하지 않았다. 재실행 시에는 실습 DB에 가입한 **별도 관리자 테스트 계정**의 이메일을 확인하고 역할 변경 결과가 1행인지 확인한다. 해당 계정으로 다시 로그인한 뒤 `/admin/reservations/2`에서 요청사항을 대조한다. 롤백 버전의 고객 화면에서는 두 예약의 상세 조회를 확인하고, 요청사항 보존 여부는 스냅샷으로 판정한다.

두 버전의 기동, 고객·관리자 상세 조회, 롤백 전후 데이터 비교가 모두 성공하면 이 조합에서 앱 단독 롤백이 가능하다고 판정한다. 상세 조회가 실패하면 이미지 ID, 예약 ID, HTTP 상태와 컨테이너 로그의 원인을 기록하고 파일럿 배포 판단을 보류한다.
