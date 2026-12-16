# SchematicBuilder

스키매틱(`.schem`) 기반 **건물 설치권** 플러그인 (Paper 1.21.4 ~ 26.x).
설치권을 들고 원하는 위치를 지정하면, 자신에게만 보이는 고스트 미리보기로 확인한 뒤 내 WorldGuard 영역 안에 건물을 바로 설치할 수 있습니다.

## 특징

- **플레이어 전용 고스트 미리보기**: 순수 Paper API(`BlockDisplay`)만 사용하며 패킷 라이브러리가 필요 없습니다. 보이지 않는 내부 블록은 그리지 않습니다.
- **설치 가능 여부 표시**: 설치 가능하면 초록, 불가능하면 빨강으로 빛나고, 액션바에 이유가 표시됩니다(영역 이탈, 블록 겹침, 재료 부족 등).
- **WorldGuard 검증**: 회전이 적용된 건물 전체 범위가 내가 **Owner**인 영역 안에 들어가야 설치됩니다.
- **FAWE 비동기 설치**: 붙여넣기를 비동기로 처리해 서버 TPS를 지킵니다. 쿨타임이 있고, 60초 안에는 `/sb undo`로 되돌릴 수 있습니다.
- **재료 소모 (선택)**: 건물을 이루는 블록을 인벤토리에서 소모합니다. 되돌리면 반환됩니다.
- **설치권 꾸미기**: 손에 든 아이템을 설치권 모양으로 지정할 수 있고(아이템 모델·인챈트 등 유지), 스키매틱마다 표시 이름을 정할 수 있습니다.

## 요구 사항

| 항목 | 버전 |
|---|---|
| 서버 | Paper 1.21.4 ~ 26.x |
| Java | 21 이상 |
| 필수 플러그인 | [FastAsyncWorldEdit](https://www.spigotmc.org/resources/13932/), [WorldGuard](https://enginehub.org/worldguard) |

## 조작법 (설치권을 메인 손에 들고)

| 입력 | 동작 |
|---|---|
| 우클릭 | 바라보는 위치(최대 12블록)를 설치 기준점으로 지정 / 이동 |
| 좌클릭 | 시계 방향 90° 회전 |
| 웅크리기 + 우클릭 | 설치 확정 (설치권 1개 소모) |

슬롯을 바꾸거나, 접속을 종료하거나, 사망하면 미리보기가 즉시 사라집니다.

## 명령어

| 명령어 | 설명 | 권한 |
|---|---|---|
| `/sb list` | 스키매틱 목록 (클릭하면 상세 정보) | `schematicbuilder.use` |
| `/sb info <스키매틱>` | 크기, 블록 수, 필요 재료 | `schematicbuilder.use` |
| `/sb undo` | 최근 60초 안에 설치한 건물 되돌리기 (설치권·재료 반환) | `schematicbuilder.use` |
| `/sb give <플레이어> <스키매틱> [수량]` | 설치권 지급 | `schematicbuilder.admin` |
| `/sb save <이름>` | WorldEdit 선택 영역(없으면 클립보드)을 `.schem`으로 저장 | `schematicbuilder.admin` |
| `/sb setitem [스키매틱]` | 손에 든 아이템을 설치권 모양으로 지정. 스키매틱을 생략하면 기본값, 빈손이면 초기화 | `schematicbuilder.admin` |
| `/sb setmodel` | 손에 든 아이템의 재질·`item_model`·`custom_model_data`만 config에 저장 (커스텀 모델 아이템용) | `schematicbuilder.admin` |
| `/sb setname <스키매틱> [이름]` | 표시 이름 지정(MiniMessage). 이름을 생략하면 초기화 | `schematicbuilder.admin` |
| `/sb reload` | config, vouchers.yml, 스키매틱 다시 불러오기 | `schematicbuilder.admin` |

### 권한

| 권한 | 기본값 | 설명 |
|---|---|---|
| `schematicbuilder.use` | 모두 | 설치권 사용, list/info/undo |
| `schematicbuilder.admin` | OP | 관리 명령어 |
| `schematicbuilder.bypass.region` | OP | WorldGuard 소유권 검사 무시 |
| `schematicbuilder.bypass.materials` | 없음 | 재료 소모 면제 |

## 사용 예

```
//pos1, //pos2 로 건물 선택
/sb save small_house
/sb setname small_house <aqua>작은 집
(다이아몬드를 손에 들고) /sb setitem small_house
/sb give Steve small_house 3
```

`.schem` 파일을 `plugins/SchematicBuilder/schematics/`에 직접 넣은 뒤 `/sb reload`해도 됩니다.

## 설정

`config.yml`에서 바꿀 수 있는 항목:

- `voucher.material`, `voucher.item-model`, `voucher.custom-model-data`: 설치권 기본 모양. 리소스팩 모델을 쓰려면 직접 적거나 `/sb setmodel`로 손에 든 아이템에서 가져옵니다
- `preview.*`: 지정 거리, 최대 미리보기 엔티티 수(넘으면 테두리만 표시), 발광 색
- `placement.*`: 쿨타임, 되돌리기 시간, 겹쳐도 되는 블록 목록(머티리얼 이름 또는 `#블록태그`)
- `materials.required`: 재료 소모 여부, `materials.exclude`: 재료 계산에서 뺄 블록
- `messages.*`: 모든 메시지 ([MiniMessage](https://docs.advntr.dev/minimessage/format.html))

`/sb setitem`으로 지정한 모양과 `/sb setname`으로 정한 이름은 `vouchers.yml`에 저장되며, `setitem` 모양이 config 값보다 우선합니다.

ItemsAdder 같은 플러그인의 아이템은 `/sb setitem`으로 통째로 복사하면 그 플러그인의 태그까지 따라옵니다. 모델만 쓰려면 `/sb setmodel`을 쓰세요.

## 알려진 제한

- 영역 검사는 바운딩 박스 꼭짓점 8개를 기준으로 합니다. 직육면체 영역에서는 정확하지만, 오목한 폴리곤 영역에서는 꼭짓점이 모두 안쪽이어도 가운데 일부가 밖으로 나갈 수 있습니다.
- 재료 계산은 문·침대·큰 식물(2칸)과 겹반블록만 보정합니다. 양초 개수나 바다 피클처럼 한 칸에 여러 개가 들어가는 블록은 1개로 셉니다.
- 이미 지급된 설치권의 모양과 이름은 바뀌지 않습니다. 설치권은 PDC에 저장된 ID로 인식하므로 계속 정상 동작합니다.

## 빌드

```bash
./gradlew build
# → build/libs/SchematicBuilder-<version>.jar
```

## 라이선스

[MIT License](LICENSE) — 상업적 이용, 수정, 재배포를 포함해 자유롭게 사용할 수 있습니다. 저작권 표시와 라이선스 문구만 함께 남겨 주세요.
