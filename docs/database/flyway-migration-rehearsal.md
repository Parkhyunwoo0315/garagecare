# Flyway 마이그레이션 리허설

> Version: 1.1.0  
> Status: In Progress  
> Last Updated: 2026-12-21

---

로컬 PostgreSQL 17.11에서 기존 예약 1건을 보존하며 V1 기준점을 등록하고 V2·V3를 적용했다. 활성 예약이 중복된 별도 DB에서는 V2가 중단됐고, 적용 전 백업을 복원한 세 번째 DB에서는 기준 조회 결과가 일치했다.

**배포 중단 기준** — 같은 차량·날짜·시간에 취소되지 않은 예약이 2건 이상인 슬롯이 하나라도 나오면 V1 기준점 등록 전에 중단한다. 아래 4절에서만 테스트 데이터로 이 조건을 넘겨 V2의 실패 동작을 재현한다.

| 용도 | 실제 DB | 확인 결과 |
| --- | --- | --- |
| 정상 적용 | `gc85_normal_20261221_224940` | V1 Baseline, V2·V3 Success, validate 성공 |
| 중복 재현 | `gc85_duplicate_20261221_224940` | 종료 코드 1, V2 롤백, V2·V3 Pending |
| 백업 복원 | `gc85_restore_20261221_224940` | 예약 행·중복 슬롯 수·스키마 검사 결과의 diff 없음 |

## 1. 로컬 환경 준비

GarageCare 저장소 루트에서 같은 터미널로 순서대로 실행한다. 기준 DB는 #84에서 사용한 V3 상태의 `garagecare_lab`이다. 스키마만 복사하고 예약 데이터는 실습용으로 생성한다. 실행마다 새 DB 이름과 결과 디렉터리를 사용한다.

~~~bash
LAB=garagecare-flyway-lab
STAMP=$(date +%Y%m%d_%H%M%S)
NORMAL="gc85_normal_$STAMP"
DUP="gc85_duplicate_$STAMP"
RESTORED="gc85_restore_$STAMP"
OUT="$HOME/Downloads/gc85_$STAMP"

mkdir -p "$OUT"

gc_sql() {
  docker exec -i "$LAB" psql -X -v ON_ERROR_STOP=1 \
    -U lab_user -d "$@"
}

gc_sql garagecare_lab -c \
  "SELECT current_database(), current_setting('server_version');"

ls src/main/resources/db/migration/
~~~

서버 버전은 17.11이었다. 마이그레이션 디렉터리에서 다음 두 파일을 확인했다.

- `V2__prevent_duplicate_active_vehicle_reservations.sql`
- `V3__add_request_note_to_reservations.sql`

## 2. 적용 전 스키마 재현 및 백업

### 스키마 복사

새 DB에는 이미 `public`이 있다. 최초 복원은 덤프의 `CREATE SCHEMA public;`에서 충돌해 트랜잭션 전체가 롤백됐다. 이어서 인덱스를 제거하려 했을 때도 객체가 없다는 오류가 발생했다. 재현할 때는 아래처럼 원본 덤프를 보관하고 복사본에서 해당 한 줄을 제외한다.

~~~bash
docker exec "$LAB" pg_dump -U lab_user -d garagecare_lab \
  --schema-only --no-owner --no-privileges \
  --schema=public --exclude-table=public.flyway_schema_history \
  > "$OUT/schema.sql" &&
docker exec "$LAB" createdb -U lab_user "$NORMAL" &&
sed '/^CREATE SCHEMA public;$/d' "$OUT/schema.sql" \
  > "$OUT/schema-for-existing-public.sql" &&
gc_sql "$NORMAL" --single-transaction < "$OUT/schema-for-existing-public.sql" &&
echo "스키마 복원 완료"
~~~

~~~bash
gc_sql "$NORMAL" -c "
SELECT to_regclass('public.reservations') IS NOT NULL AS reservations_exists,
       to_regclass('public.uq_reservation_vehicle_active_slot') IS NOT NULL AS v2_index_exists,
       EXISTS (
         SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'public' AND table_name = 'reservations'
           AND column_name = 'request_note'
       ) AS v3_note_exists,
       to_regclass('public.flyway_schema_history') IS NOT NULL AS history_exists;"
~~~

순서대로 `t | t | t | f`여야 한다. 예약 테이블·V2 인덱스·V3 컬럼이 있고 Flyway 이력 테이블은 없다. 대상과 상태가 다르면 다음 단계로 진행하지 않는다.

### 기존 예약 준비

새로 복사한 정상 검증 DB에서 V2 인덱스와 V3 컬럼을 제거하고 테스트 회원·차량·예약을 1건씩 만든다.

~~~bash
if [[ "$NORMAL" == gc85_normal_* && "$(gc_sql "$NORMAL" -Atc 'SELECT current_database()')" == "$NORMAL" ]]; then
  gc_sql "$NORMAL" --single-transaction <<'SQL'
DROP INDEX public.uq_reservation_vehicle_active_slot;
ALTER TABLE public.reservations DROP COLUMN request_note;

INSERT INTO public.members (id, active, email, name, password, role)
VALUES (1, true, 'lab@example.invalid', '실습회원', 'unused', 'MEMBER');

INSERT INTO public.vehicles (id, member_id, model, vehicle_number)
VALUES (1, 1, '테스트차량', 'LAB-001');

INSERT INTO public.reservations
    (member_id, vehicle_id, reservation_date, reservation_time, status)
VALUES
    (1, 1, DATE '2027-01-15', TIME '10:00', 'PENDING');
SQL
fi
~~~

### 기준값과 복구용 백업 저장

같은 SQL 파일을 복원 후에도 사용한다. 마지막 행의 열 순서는 Flyway 이력 테이블, V2 인덱스, V3 컬럼의 존재 여부다.

~~~bash
cat > "$OUT/check-before.sql" <<'SQL'
SELECT id, member_id, vehicle_id, reservation_date, reservation_time, status
FROM public.reservations
ORDER BY id;

SELECT count(*) AS duplicate_active_slots
FROM (
  SELECT vehicle_id, reservation_date, reservation_time
  FROM public.reservations
  WHERE status <> 'CANCELED'
  GROUP BY vehicle_id, reservation_date, reservation_time
  HAVING count(*) > 1
) AS duplicates;

SELECT to_regclass('public.flyway_schema_history') IS NOT NULL AS history_exists,
       to_regclass('public.uq_reservation_vehicle_active_slot') IS NOT NULL AS v2_index_exists,
       EXISTS (
         SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'public' AND table_name = 'reservations'
           AND column_name = 'request_note'
       ) AS v3_note_exists;
SQL

gc_sql "$NORMAL" -At -F '|' < "$OUT/check-before.sql" > "$OUT/before.txt" &&
cat "$OUT/before.txt"
~~~

~~~text
1|1|1|2027-01-15|10:00:00|PENDING
0
f|f|f
~~~

테스트 예약 1건, 중복 슬롯 0개, 세 객체가 모두 없는 상태를 확인한 뒤 V1 등록 전에 백업한다.

~~~bash
DUMP85="$OUT/before-flyway.dump"

docker exec "$LAB" pg_dump -U lab_user -d "$NORMAL" -Fc > "$DUMP85" &&
docker exec -i "$LAB" pg_restore --list < "$DUMP85" > "$OUT/archive-list.txt" &&
head -15 "$OUT/archive-list.txt"
~~~

실제 아카이브는 `CUSTOM` 형식이며 목차는 39개 항목이었다. 재실행 시 목차의 `dbname`이 현재 `$NORMAL`과 일치하는지 확인한다.

## 3. 정상 적용 및 예약 동작 검증

Flyway Community 13.15.0 컨테이너가 로컬 PostgreSQL 컨테이너와 네트워크를 공유한다. 아래 접속 정보는 실습 DB 전용이다.

~~~bash
gc_flyway() {
  local target_db="$1"
  shift
  docker run --rm --platform linux/amd64 \
    --network "container:$LAB" \
    -v "$PWD/src/main/resources/db/migration:/flyway/sql:ro" \
    redgate/flyway:13.15.0 \
    "-url=jdbc:postgresql://127.0.0.1:5432/$target_db" \
    -user=lab_user -password=local_lab_only \
    -schemas=public -locations=filesystem:/flyway/sql "$@"
}
~~~

~~~bash
gc_flyway "$NORMAL" -baselineVersion=1 baseline &&
gc_flyway "$NORMAL" migrate &&
gc_flyway "$NORMAL" info &&
gc_flyway "$NORMAL" validate
~~~

V1은 기존 스키마에 등록한 기준점이다. `info`에서 스키마 버전 3, V1 `Baseline`, V2·V3 `Success`를 확인했다. 마지막 `validate`는 `Successfully validated 3 migrations`로 끝났다.

~~~bash
gc_sql "$NORMAL" <<'SQL'
SELECT id, member_id, vehicle_id, reservation_date, reservation_time, status,
       request_note IS NULL AS existing_note_is_null
FROM public.reservations ORDER BY id;

SELECT data_type, character_maximum_length, is_nullable
FROM information_schema.columns
WHERE table_schema = 'public' AND table_name = 'reservations'
  AND column_name = 'request_note';
SQL
~~~

기존 예약의 ID·회원·차량은 모두 1이고 일시는 `2027-01-15 10:00:00`, 상태는 `PENDING`이었다. 기존 행의 요청사항은 NULL이고 컬럼 정의는 `character varying(1000)`, `is_nullable = YES`였다.

동일 슬롯 입력은 별도 명령으로 실행한다. 여기서는 고유 인덱스 오류가 기대 결과다.

~~~bash
gc_sql "$NORMAL" -c "
INSERT INTO public.reservations
  (member_id, vehicle_id, reservation_date, reservation_time, status)
VALUES (1, 1, DATE '2027-01-15', TIME '10:00', 'PENDING');"
~~~

~~~text
ERROR:  duplicate key value violates unique constraint "uq_reservation_vehicle_active_slot"
DETAIL:  Key (vehicle_id, reservation_date, reservation_time)=(1, 2027-01-15, 10:00:00) already exists.
~~~

기존 예약을 취소한 뒤 같은 슬롯에 요청사항을 포함해 다시 예약한다.

~~~bash
gc_sql "$NORMAL" --single-transaction <<'SQL'
UPDATE public.reservations SET status = 'CANCELED' WHERE id = 1;

INSERT INTO public.reservations
  (member_id, vehicle_id, reservation_date, reservation_time, status, request_note)
VALUES (1, 1, DATE '2027-01-15', TIME '10:00', 'PENDING', '브레이크 소음 점검');

SELECT id, status, request_note FROM public.reservations ORDER BY id;
SQL
~~~

실제 결과는 ID 1이 `CANCELED`, ID 3이 `PENDING`이었으며 새 예약의 요청사항은 `브레이크 소음 점검`이었다.

## 4. 중복 데이터로 V2 실패 재현

V1 등록 전 백업을 실패 검증용 DB에 복원한다. 출력된 DB 이름이 `$DUP`과 같은지 확인한다.

~~~bash
docker exec "$LAB" createdb -U lab_user "$DUP" &&
docker exec -i "$LAB" pg_restore -U lab_user -d "$DUP" \
  --single-transaction < "$DUMP85" &&
gc_sql "$DUP" -c 'SELECT current_database();'
~~~

~~~bash
gc_sql "$DUP" <<'SQL'
INSERT INTO public.reservations
  (member_id, vehicle_id, reservation_date, reservation_time, status)
VALUES (1, 1, DATE '2027-01-15', TIME '10:00', 'PENDING');

SELECT vehicle_id, reservation_date, reservation_time, count(*) AS active_count
FROM public.reservations
WHERE status <> 'CANCELED'
GROUP BY vehicle_id, reservation_date, reservation_time
HAVING count(*) > 1;
SQL
~~~

차량 1의 `2027-01-15 10:00:00` 슬롯이 한 줄 반환됐고 `active_count = 2`였다. 이 상태에서 실패 재현용 DB에만 V1을 등록하고 V2를 실행한다.

~~~bash
gc_flyway "$DUP" -baselineVersion=1 baseline &&
gc_flyway "$DUP" migrate > "$OUT/v2-failure.log" 2>&1
echo "종료 코드: $?"
cat "$OUT/v2-failure.log"
~~~

~~~text
종료 코드: 1
SQL State: P0001
ERROR: Duplicate active vehicle reservations exist. Migration aborted.
~~~

Flyway는 V2의 변경을 롤백했다고 보고했다. 실제 이력과 컬럼 상태를 확인한다.

~~~bash
gc_flyway "$DUP" info
gc_sql "$DUP" -At -F '|' < "$OUT/check-before.sql"
~~~

스키마 버전은 1이고 V2와 V3는 모두 `Pending`이었다. 원래 예약과 추가한 예약은 둘 다 남아 있었다. 중복 슬롯 수는 1, 객체 조회는 `t|f|f`로 이력 테이블만 존재했다.

## 5. 새 DB에 복원하고 적용 전 기준과 비교

2절의 백업을 세 번째 DB에 복원한다. 예약을 ID 순서로 읽고 같은 기준 쿼리를 실행해 텍스트 결과를 비교한다.

~~~bash
docker exec "$LAB" createdb -U lab_user "$RESTORED" &&
docker exec -i "$LAB" pg_restore -U lab_user -d "$RESTORED" \
  --single-transaction < "$DUMP85" &&
gc_sql "$RESTORED" -c 'SELECT current_database();' &&
gc_sql "$RESTORED" -At -F '|' < "$OUT/check-before.sql" > "$OUT/restored.txt" &&
diff -u "$OUT/before.txt" "$OUT/restored.txt" &&
echo "복구 검증 성공: 예약·중복 슬롯 수·스키마 상태가 적용 전과 일치"
~~~

실제 복원 대상은 `gc85_restore_20261221_224940`이었다. `diff -u`가 차이 없이 종료되고 성공 문구가 출력됐다. 비교한 범위는 예약의 6개 필드, 중복 활성 슬롯 수, Flyway 이력 테이블·V2 인덱스·V3 컬럼의 존재 여부다.
