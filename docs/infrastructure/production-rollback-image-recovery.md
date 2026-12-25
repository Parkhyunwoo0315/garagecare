# 서울 운영 롤백 이미지 외부 보관 및 복원 검증

> Version: 1.0.0  
> Status: Draft  
> Last Updated: 2026-12-26

---

**판정 — 복원 성공.** 2026-12-25, 서울 EC2에서 실행 중인 GarageCare 이미지를 비공개 GitHub Release에 보관했다. 원본 이미지가 없는 네이티브 amd64 러너에서 보관본을 내려받아 서울 원본과 동일한 이미지 ID로 복원했다. 복원한 앱은 PostgreSQL V3에서 기동했고, 테스트 고객이 기존 예약 상세를 조회한 뒤에도 예약 데이터와 Flyway 이력이 유지됐다.

## 복원에 사용할 식별값

아래 세 값을 비공개 저장소의 수동 워크플로에 그대로 입력한다. 파일의 전송 무결성은 아카이브 SHA-256으로, Docker가 복원한 이미지의 동일성은 전체 이미지 ID와 플랫폼으로 확인한다.

| 워크플로 입력 | 검증된 값 |
| --- | --- |
| `release_tag` | `rollback-20261225-110741` |
| `archive_sha256` | `89969329aeb379ad5ac81baf22f727ec2b88b38937549aa1f78220b5bf3c3256` |
| `image_id` | `sha256:5bce46fc413f8e25f444ebc65b49c8ff0b2dc7cbbc00b8ee20e210542b03a57b` |

보관 위치는 비공개 저장소 `Parkhyunwoo0315/garagecare-rollback-archive`의 Release다. **Assets → `rollback.tar.gz`**가 Docker 복원 파일이다. 다운로드에는 저장소 읽기 권한이 필요하다. [검증한 Release](https://github.com/Parkhyunwoo0315/garagecare-rollback-archive/releases/tag/rollback-20261225-110741)

## 원본 식별 및 보관 기록

| 확인 항목 | 결과 |
| --- | --- |
| 원본 | 서울 EC2의 `garagecare-app`, 호스트 `x86_64`, 이미지 플랫폼 `linux/amd64` |
| 이미지 선택 | 컨테이너의 `.Image`에서 전체 ID를 읽었다. 당시 `garagecare:prod`가 가리킨 ID와 위 표의 ID가 일치했고, #89 점검 이후 동일했다. |
| 용량 | Docker 보고 이미지 크기 353,477,105바이트. 내보내기 전 파일시스템 여유 15G. gzip 아카이브 169,713,125바이트. |
| 전송 검증 | 서울에서 SHA-256 검사 성공. SCP로 Mac에 복사한 뒤에도 같은 체크섬과 바이트 수를 확인했다. 독립 러너는 Release에서 다시 받은 파일을 서울 체크섬과 비교했다. |
| 서비스 상태 | 내보내기 전후 모두 `Up 3 months (healthy)`. 이미지 저장 중 운영 앱을 중지하거나 운영 DB를 복사하는 단계는 없었다. |

서울에서 사용한 내보내기 절차다. 새 보관본을 만들 때는 실행 중인 이미지 ID를 다시 읽고 새 UTC 태그와 체크섬을 발급한다.

```bash
set -euo pipefail
umask 077
APP=garagecare-app
IMAGE_ID=$(sudo docker container inspect --format '{{.Image}}' "$APP")
TAG="rollback-$(date -u +%Y%m%d-%H%M%S)"
sudo docker image inspect --format 'id={{.Id}} platform={{.Os}}/{{.Architecture}} bytes={{.Size}}' "$IMAGE_ID"
df -h "$HOME"
# 여유 공간 확인 후 진행한다.
mkdir "$HOME/$TAG"
cd "$HOME/$TAG"
sudo docker image save "$IMAGE_ID" | gzip -1 > rollback.tar.gz.part
mv rollback.tar.gz.part rollback.tar.gz
sha256sum rollback.tar.gz > rollback.tar.gz.sha256
sha256sum -c rollback.tar.gz.sha256
printf '%s\n' "$IMAGE_ID" > image-id.txt
printf '%s\n' "$TAG" > release-tag.txt
```

Mac에서는 위 네 파일을 같은 디렉터리에 복사하고 `shasum -a 256 -c rollback.tar.gz.sha256`와 `stat -f %z rollback.tar.gz`로 확인한 뒤 아카이브를 Release에 첨부했다.

## 원본 EC2 없이 복원하기

1. 비공개 저장소에서 **Actions → Restore Seoul rollback image → Run workflow**를 연다. 기본 브랜치에서 위 표의 세 값을 입력한다. 체크섬에는 64자리만, 이미지 ID에는 `sha256:` 접두사를 포함한다. 복사할 때 앞뒤 공백이나 탭이 들어가면 입력 검사에서 중단된다.
2. `recover` 작업이 새 x86_64 러너에 해당 이미지가 없는지 확인한다. Release 자산을 내려받아 SHA-256을 비교한 뒤 `docker image load`를 실행한다.
3. 작업 결과에서 전체 이미지 ID·플랫폼 확인, V3 앱 기동, 로그인 후 예약 상세 조회, DB 비교가 모두 통과했는지 확인한다. [복원 워크플로 및 실행 목록](https://github.com/Parkhyunwoo0315/garagecare-rollback-archive/actions/workflows/restore-seoul-image.yml)

같은 보관본의 다운로드와 이미지 식별만 독립적으로 재현하려면, 비공개 저장소 읽기 권한으로 GitHub CLI에 로그인한 새 Linux amd64 Docker 호스트에서 실행한다.

```bash
set -euo pipefail
test "$(uname -m)" = x86_64
IMAGE_ID=sha256:5bce46fc413f8e25f444ebc65b49c8ff0b2dc7cbbc00b8ee20e210542b03a57b
SHA=89969329aeb379ad5ac81baf22f727ec2b88b38937549aa1f78220b5bf3c3256
cd "$(mktemp -d)"
gh release download rollback-20261225-110741 \
  --repo Parkhyunwoo0315/garagecare-rollback-archive --pattern rollback.tar.gz
printf '%s  rollback.tar.gz\n' "$SHA" | sha256sum -c -
docker image load -i rollback.tar.gz
actual=$(docker image inspect --format '{{.Id}} {{.Os}}/{{.Architecture}}' "$IMAGE_ID")
test "$actual" = "$IMAGE_ID linux/amd64"
echo "$actual"
```

## 기동 및 데이터 검증 결과

비공개 저장소 `main`의 워크플로 커밋 `d8f06cf`로 수동 실행한 **Restore Seoul rollback image #2**가 성공했다. 전체 실행은 1분 27초, `recover` 작업은 1분 22초였다. 이 커밋은 복원 절차의 버전이다. 운영 앱의 원본은 위 표의 Docker 이미지 ID로 식별했다.

| 확인할 질문 | 검증 방법 및 결과 |
| --- | --- |
| 보관본만으로 동일 이미지를 복원할 수 있는가? | 러너가 Release 자산의 체크섬을 검증하고 로드했다. 전체 이미지 ID와 `linux/amd64`가 서울 원본과 일치했다. |
| V3에서 기동하는가? | 격리된 PostgreSQL 17.11에 V1 기준점과 V2·V3를 적용하고 테스트 예약을 준비했다. 복원 이미지를 `prod` 프로필, Hibernate `validate`, 앱 Flyway 비활성화로 실행했다. `GET /actuator/health`가 HTTP 200 및 `UP` 검사를 통과했다. |
| 고객이 기존 예약을 열 수 있는가? | 테스트 고객의 세션으로 `GET /reservations/2`를 호출했다. HTTP 200 응답에서 차량 `CI-087`, 2027-01-27 23:46 및 대기 상태를 확인했다. |
| 앱 기동과 조회 후 데이터가 보존됐는가? | 기동 전과 조회 후의 예약 ID·회원·차량·날짜·시간·상태·요청사항을 비교했다. 예약 행과 Flyway V1~V3 이력(적용 순번·버전·유형·스크립트·체크섬·성공 여부) 모두 차이가 없었다. |

이번 결과로 운영 호스트 외부에서 롤백 이미지를 확보하고 단독 기동하는 절차를 검증했다. 다음 통합 리허설에서는 같은 V3 실습 DB에서 배포 후보로 예약을 만든 뒤, 이 문서의 이미지 ID로 교체해 해당 예약을 다시 조회한다. [서울용 배포 후보의 고정 참조](./pilot-amd64-release-image.md)
