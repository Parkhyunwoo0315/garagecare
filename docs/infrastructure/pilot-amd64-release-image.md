# 서울 파일럿 배포용 amd64 후보 이미지

> Version: 1.0.0  
> Status: Draft  
> Last Updated: 2026-12-25

---

**판정: 후보 검증 통과.** GitHub Actions의 네이티브 x86_64 러너에서 GHCR의 고정 참조로 이미지를 받아 PostgreSQL V3에 연결했다. 고객 로그인 후 기존 예약의 상세 조회에 성공했고, 앱 기동 전후 Flyway 이력이 일치했다. 다음 운영 롤백 리허설에서는 아래 참조를 후보 이미지로 사용한다. [성공한 검증 작업](https://github.com/Parkhyunwoo0315/garagecare/actions/runs/51631952114/job/159601000655)

```text
ghcr.io/parkhyunwoo0315/garagecare@sha256:c9dd003a207fa79465b17555c348f31760b873f8d8722647a9c720e86ddc52da
```

## 산출물과 출처

| 항목 | 확인값 |
| --- | --- |
| 애플리케이션 소스 커밋 및 이미지 revision 라벨 | `bd42cbebf236be8918b6e2a48623907ab38dbbc0` |
| 게시 태그 | `ghcr.io/parkhyunwoo0315/garagecare:pilot-amd64-bd42cbebf236-20261225_015228` |
| 위 고정 참조가 가리키는 객체 | OCI 이미지 인덱스 |
| 인덱스에서 선택한 플랫폼 / 이미지 매니페스트 | `linux/amd64` / `sha256:fe868e3190ae7eff0bf71396ba8f6d0fd4bc9d5ce7c7445c56124dc04a27aef8` |
| 검증 워크플로 커밋 | `b6f327d1048187a224f9f79d1a7f2dbcdfb41946` |
| 실행 환경 | GitHub-hosted `ubuntu-24.04`, 호스트 `x86_64`, PostgreSQL 17.11, Flyway 13.15.0 |

## 빌드와 게시

GarageCare 저장소 루트에서 GHCR 쓰기 권한으로 로그인한 상태를 전제로 한다. 아래 명령은 같은 소스에서 **새 후보**를 게시하는 절차다. 이미 검증된 후보를 다시 실행할 때는 다음 절의 고정 참조를 사용한다.

```bash
CAND=bd42cbebf236be8918b6e2a48623907ab38dbbc0
IMAGE=ghcr.io/parkhyunwoo0315/garagecare
TAG="pilot-amd64-bd42cbebf236-$(date +%Y%m%d_%H%M%S)"
OUT=$(mktemp -d)

mkdir "$OUT/source" &&
git archive -o "$OUT/source.tar" "$CAND" &&
tar -xf "$OUT/source.tar" -C "$OUT/source" &&
docker buildx build --platform linux/amd64 \
  --label "org.opencontainers.image.revision=$CAND" \
  --label "org.opencontainers.image.source=https://github.com/Parkhyunwoo0315/garagecare" \
  --tag "$IMAGE:$TAG" --metadata-file "$OUT/build-metadata.json" \
  --push "$OUT/source" &&
DIGEST=$(jq -er '."containerimage.digest"' "$OUT/build-metadata.json") &&
docker buildx imagetools inspect "$IMAGE@$DIGEST"
```

## 같은 산출물로 재검증

GHCR 읽기 권한이 있는 Linux x86_64 테스트 호스트에서 실행한다. 러너는 빌드한 Mac과 독립된 환경이므로 레지스트리에서 실제로 이미지를 읽을 수 있는지도 함께 검증한다.

```bash
REF=ghcr.io/parkhyunwoo0315/garagecare@sha256:c9dd003a207fa79465b17555c348f31760b873f8d8722647a9c720e86ddc52da
test "$(uname -m)" = x86_64 &&
docker pull --platform linux/amd64 "$REF" &&
docker image inspect --format 'platform={{.Os}}/{{.Architecture}} revision={{index .Config.Labels "org.opencontainers.image.revision"}}' "$REF"
```

기대 출력은 `platform=linux/amd64 revision=bd42cbebf236be8918b6e2a48623907ab38dbbc0`이다. DB 구성부터 로그인 검증까지의 실행 명령은 [검증에 사용한 워크플로](https://github.com/Parkhyunwoo0315/garagecare/blob/b6f327d1048187a224f9f79d1a7f2dbcdfb41946/.github/workflows/pilot-amd64-verification.yml)에 있다. 같은 검사를 반복하려면 [실행 페이지](https://github.com/Parkhyunwoo0315/garagecare/actions/runs/51631952114)에서 **Re-run all jobs**를 선택한다.

## 검증 항목과 결과

| 확인 항목 | 통과 근거 |
| --- | --- |
| 이미지 출처 | 고정 참조 pull 성공. 플랫폼과 revision 라벨이 기대값과 일치했다. |
| V3 DB 준비 | 후보 커밋의 스키마와 마이그레이션으로 V1 baseline, V2·V3 migrate, validate에 성공했다. 앱 실행 전에 테스트 고객·차량·예약 #2를 생성했다. |
| 서비스 기동 | 같은 이미지를 prod 프로필, Hibernate validate, 앱 Flyway 비활성화로 실행했다. GET /actuator/health가 HTTP 200과 JSON 상태 UP을 반환했다. |
| 기존 예약 조회 | 테스트 고객으로 로그인하고 세션 쿠키로 GET /reservations/2를 호출했다. HTTP 200 응답 HTML에서 차량 CI-087, 일시 2027.01.27 23:46, 상태 ‘예약 대기’, 요청사항 ‘amd64 예약 조회 검증’을 모두 확인했다. |
| 이력 보존 | 기동 전과 상세 조회 후 Flyway 이력을 적용 순번으로 정렬해 비교했다. V1~V3의 순번·버전·유형·스크립트·체크섬·성공 여부가 모두 일치했다. |

## 실행 기록 및 후속 범위

첫 시도에서는 GHCR 로그인 후 pull 단계에서 `manifest unknown`이 발생했다. 같은 워크플로 커밋과 고정 참조로 다시 실행해 모든 단계가 성공했다. 첫 실패의 원인은 확정되지 않았다. 재실행 전체 소요 시간은 56초였고, `actions/checkout@v4`의 Node.js 런타임 관련 경고 1건이 표시됐다. [재실행 #2](https://github.com/Parkhyunwoo0315/garagecare/actions/runs/51631952114/attempts/2)

서울 운영 배포 판단에는 **현재 운영 이미지의 외부 보관·복구 검증**과 **이번 후보에서 실제 운영 이미지로 되돌리는 롤백 리허설**이 남아 있다. [운영 이미지 점검 기록](./pilot-release-image-verification.md)
