# 파일럿 배포 대상 이미지 및 운영 롤백 이미지 확인

> Version: 1.0.1  
> Status: Draft  
> Last Updated: 2026-12-25

---

**배포 판단: 보류.** #87에서 검증한 두 이미지는 Mac에서 같은 ID로 확인됐고 플랫폼은 모두 `linux/arm64`였다. 서울 EC2에서 실행 중인 이미지는 `linux/amd64`다. 서울용 후보 산출물, 운영 이미지의 외부 복구 경로, 이 두 산출물을 사용한 롤백 결과가 확인되면 배포 여부를 다시 판단한다.

점검 대상은 서울(`ap-northeast-2`) EC2 호스트 `ip-172-31-17-27.ap-northeast-2.compute.internal`의 `garagecare-app`과 [#87 로컬 리허설](./app-deployment-rollback-rehearsal.md)의 두 이미지다. Mac 기록 디렉터리의 생성 시각은 2026-12-24 23:42:37이며, EC2 측은 제공된 SSH 조회 로그를 기준으로 한다. 운영 컨테이너 상태는 조회 시점에 `Up 3 months (healthy)`였다.

## 확인할 질문 · 비교 대상 · 판정

| 확인할 질문 | 비교 대상 | 판정과 근거 |
| --- | --- | --- |
| #87에서 검증한 후보를 Mac에서 다시 선택할 수 있는가? | #87 후보 ID ↔ 현재 Mac 후보 태그의 이미지 ID | **확인.** 전체 ID 일치(`issue_87_id_match=yes`). 해당 Mac에서 후보를 ID로 지정할 수 있다. |
| #87의 이전 이미지도 보존됐는가? | #87 이전 ID ↔ 현재 Mac 이전 태그의 이미지 ID | **확인.** 전체 ID 일치(`issue_87_id_match=yes`). |
| 서울에서 현재 실행 중인 롤백 대상은 무엇인가? | 컨테이너의 `.Image` ↔ 서울 로컬 이미지의 `.Id` ↔ 시작 참조 `garagecare:prod`가 지금 가리키는 ID | **같은 호스트에서 식별 완료.** 세 값 모두 아래의 서울 운영 ID와 일치했다. 태그 일치 판정은 조회 시점에 한정한다. |
| 서울 운영 이미지가 #87의 이전 버전과 같은가? | 서울 운영 이미지 ↔ Mac 이전 이미지의 플랫폼·이미지 ID·소스 커밋 | **플랫폼이 다르며 소스 커밋 동일성은 미확인.** 서울은 amd64, Mac은 arm64다. 서울 이미지에 revision 라벨이 없어 #87 이전 커밋과의 일치를 판정할 수 없다. |
| 서울 플랫폼용 후보가 확보·검증됐는가? | Mac 후보의 플랫폼 ↔ 서울 실행 이미지의 플랫폼 | **미확인.** 이번에 식별한 후보는 arm64다. amd64 후보의 고정 참조나 해당 플랫폼에서의 검증 결과는 이번 자료에 없다. |
| 서버를 교체한 뒤에도 같은 운영 이미지를 복구할 수 있는가? | 서울 로컬 ID ↔ 외부 레지스트리 참조 또는 보관본 | **미확인.** 서울의 `RepoDigests=[]`. 외부 보관본 및 별도 호스트에서의 복구 결과가 없다. |

## 이미지 식별 기록

| 대상 | 보관을 확인한 호스트 | 태그 | 플랫폼 | 소스 커밋 근거 |
| --- | --- | --- | --- | --- |
| #87 이전 | Mac | `garagecare:gc87-prev-6eae7ab764f0` | `linux/arm64` | #87 빌드 기록: `6eae7ab764f0b9a1878d2f33a780e76de622f4c1` |
| #87 후보 | Mac | `garagecare:gc87-cand-bd42cbebf236` | `linux/arm64` | #87 빌드 기록: `bd42cbebf236be8918b6e2a48623907ab38dbbc0` |
| 서울 운영 | 서울 EC2 | `garagecare:prod` | `linux/amd64` (호스트 `x86_64`) | `org.opencontainers.image.revision` 미기록 |

| 대상 | 로컬 Docker가 반환한 전체 이미지 ID | 로컬 Docker가 반환한 RepoDigests |
| --- | --- | --- |
| #87 이전 | `sha256:78c4c910f3b88bf23fa7dd22a74e2f589ffa56c029c7fa9fad3fb77995fd898f` | `garagecare@sha256:78c4c910f3b88bf23fa7dd22a74e2f589ffa56c029c7fa9fad3fb77995fd898f` |
| #87 후보 | `sha256:a4b9057470579054e2aca3eb760811f90490786ccc1c72373ddb3b5dc7832d07` | `garagecare@sha256:a4b9057470579054e2aca3eb760811f90490786ccc1c72373ddb3b5dc7832d07` |
| 서울 운영 | `sha256:5bce46fc413f8e25f444ebc65b49c8ff0b2dc7cbbc00b8ee20e210542b03a57b` | `[]` |

Mac의 RepoDigests는 로컬 조회 결과다. 이 참조로 외부 레지스트리에서 다시 받을 수 있는지는 검증하지 않았다. 서울 운영 이미지도 위 ID로 현재 호스트에서 조회했으며, 이번 점검에서는 컨테이너 재생성이나 타 호스트 복원을 수행하지 않았다.

## 읽기 전용 재확인 명령

### Mac — #87 이미지

저장한 출력은 `~/Downloads/garagecare-pilot-images-20261224_234237/candidate.txt`와 같은 디렉터리의 `previous.txt`에 있다. 아래 결과의 `id`를 위 표의 해당 행과 대조한다.

```bash
for tag in garagecare:gc87-cand-bd42cbebf236 garagecare:gc87-prev-6eae7ab764f0; do
  docker image inspect --format 'tags={{json .RepoTags}} id={{.Id}} platform={{.Os}}/{{.Architecture}} digests={{json .RepoDigests}}' "$tag"
done
```

### 서울 EC2 — 실행 중인 컨테이너에서 출발

```bash
hostname
uname -m
APP=garagecare-app
sudo docker ps --filter "name=^/${APP}$" --format '{{.Names}} {{.Image}} {{.Status}}'

RUNNING_ID=$(sudo docker container inspect --format '{{.Image}}' "$APP")
START_REF=$(sudo docker container inspect --format '{{.Config.Image}}' "$APP")
printf 'start_ref=%s\nrunning_image_id=%s\n' "$START_REF" "$RUNNING_ID"

sudo docker image inspect --format 'id={{.Id}} platform={{.Os}}/{{.Architecture}} tags={{json .RepoTags}} digests={{json .RepoDigests}} revision={{with .Config.Labels}}{{with index . "org.opencontainers.image.revision"}}{{.}}{{else}}미기록{{end}}{{else}}미기록{{end}}' "$RUNNING_ID"

if REF_ID=$(sudo docker image inspect --format '{{.Id}}' "$START_REF"); then
  if [ "$REF_ID" = "$RUNNING_ID" ]; then
    echo 'start_ref_matches_running_image=yes'
  else
    echo 'start_ref_matches_running_image=no'
  fi
else
  echo 'start_ref_lookup=not_found'
fi
```

이번 결과는 `yes`였다. 재점검에서 `no` 또는 `not_found`가 나오면 실행 중인 컨테이너에서 읽은 전체 ID로 로컬 이미지 존재 여부를 다시 확인한다.

## 배포 보류를 해제하기 위한 후속 검증

1. **서울용 후보 고정.** 후보 커밋으로 빌드한 `linux/amd64` 산출물의 플랫폼과 고정 참조를 기록하고, 독립된 환경에서 같은 산출물을 확보할 수 있는지 확인한다.
2. **운영 롤백 이미지 확보.** 위 서울 운영 ID의 산출물을 보관할 경로를 정하고, 별도 호스트에서 복구해 플랫폼과 이미지 식별 정보를 대조한다. 운영 커밋은 빌드 기록 등으로 추적할 수 있을 때 기입한다.
3. **실제 조합으로 #87 재검증.** 격리된 amd64 환경과 같은 V3 실습 DB에서 후보로 예약을 생성하고 관리자 상세의 요청사항을 확인한다. 확보한 운영 이미지로 교체한 뒤 고객이 기존·신규 예약을 모두 조회할 수 있는지, 교체 전후 예약과 Flyway 이력이 일치하는지 확인한다.
