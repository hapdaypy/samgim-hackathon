<div align="center">

<a href="https://samgim.finel.co.kr/"><img src="docs/assets/formmate-logo.png" width="180" alt="FormMate 대표 이미지" /></a>

# FormMate

### 혼자 운동해도, 자세는 혼자 고민하지 않도록.

운동 영상에서 어깨와 골반의 좌우 차이를 확인하고, 궁금한 동작은 영상통화나 채팅으로 트레이너에게 물어보세요.

**[서비스 바로가기](https://samgim.finel.co.kr/)** · **[시연 영상](#시연-영상)** · **[실행 방법](#로컬에서-실행하기)** · **[팀 소개](#team-23--삼김)**

![React](https://img.shields.io/badge/React_19-20232A?logo=react&logoColor=61DAFB)
![TypeScript](https://img.shields.io/badge/TypeScript-3178C6?logo=typescript&logoColor=white)
![Java](https://img.shields.io/badge/Java_21-ED8B00)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-6DB33F?logo=springboot&logoColor=white)
![MediaPipe](https://img.shields.io/badge/MediaPipe-0097A7?logo=google&logoColor=white)

</div>

![FormMate 서비스 홈](docs/assets/home.png)

## 우리가 줄이고 싶은 낭비

- **불균형한 자세로 운동하는 시간** — 운동을 오래 하는 것만큼, 자신의 자세를 확인할 기회가 필요합니다.
- **원하는 PT 선생님을 고르는 시간** — 운동 종목과 코칭 방식에 맞는 트레이너를 찾고 연결합니다.
- **PT를 받기 위해 돈을 모으는 노력** — 필요한 자세 피드백을 받을 수 있는 접근 경로를 만들고자 합니다.

FormMate는 **측정 → 코칭 연결 → 피드백**을 한 서비스 안에서 이어갑니다.

## 세 가지 주요 기능

| 기능 | 이용 흐름 |
| --- | --- |
| **① AI 불균형 측정** | 운동 영상을 선택하고 자세를 분석합니다. 관절 좌표를 바탕으로 좌우 기울기·쏠림 등을 살펴보고 운동 기록을 확인합니다. |
| **② 실시간 영상 코칭** | 트레이너를 탐색하고 통화를 요청합니다. 영상통화에서 자세와 측정 결과를 함께 보며 코칭받는 흐름을 제공합니다. |
| **③ 영상 피드백 채팅** | 운동 영상과 질문을 트레이너에게 보내고, 채팅으로 피드백을 주고받습니다. |

일반 회원과 트레이너의 이용 화면을 구분하며, 트레이너 프로필·요청 관리·리뷰 기능도 함께 구성했습니다. 배포 환경과 계정 권한에 따라 이용할 수 있는 화면은 달라질 수 있습니다.

## 시연 영상

미리보기는 빠르게 재생됩니다. 화면을 누르면 원본 영상을 내려받을 수 있습니다.

### 실시간 영상 코칭

스쿼트 측정 결과를 코치에게 공유합니다. 코치는 영상통화로 동작을 보면서 어느 쪽 어깨가 먼저 내려가는지 알려줍니다.

<table align="center">
<tr><th width="330">사용자</th><th width="330">코치</th></tr>
<tr>
<td align="center"><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/live-user.mp4"><img src="docs/assets/demos/live-user.gif" alt="실시간 영상 코칭 사용자 화면" width="224" /></a><br /><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/live-user.mp4">MP4 다운로드 · 28초</a></td>
<td align="center"><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/live-coach.mp4"><img src="docs/assets/demos/live-coach.gif" alt="실시간 영상 코칭 코치 화면" width="224" /></a><br /><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/live-coach.mp4">MP4 다운로드 · 24초</a></td>
</tr>
</table>

### 영상 피드백 채팅

사용자가 운동 영상과 질문을 보내면 코치가 해당 장면에 답변을 남깁니다. 답변의 **00:05**를 누르면 그 장면부터 다시 볼 수 있습니다.

<table align="center">
<tr><th width="330">사용자</th><th width="330">코치</th></tr>
<tr>
<td align="center"><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/chat-user.mp4"><img src="docs/assets/demos/chat-user.gif" alt="영상 피드백 채팅 사용자 화면" width="224" /></a><br /><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/chat-user.mp4">MP4 다운로드 · 19초</a></td>
<td align="center"><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/chat-coach.mp4"><img src="docs/assets/demos/chat-coach.gif" alt="영상 피드백 채팅 코치 화면" width="224" /></a><br /><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/chat-coach.mp4">MP4 다운로드 · 17초</a></td>
</tr>
</table>

### 카카오 로그인과 크레딧 사용

카카오로 로그인한 뒤 테스트 결제로 크레딧을 충전합니다. 코칭이 끝나면 마이페이지에서 사용 내역과 잔액을 확인할 수 있습니다.

<p align="center">
<a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/credits.mp4"><img src="docs/assets/demos/credits.gif" alt="사용자의 카카오 로그인, 테스트 충전, 영상 코칭과 사용 내역 확인" width="224" /></a><br /><a href="https://github.com/samgim-hackathon-team/samgim-hackathon/raw/refs/heads/main/docs/assets/demos/credits.mp4">MP4 다운로드 · 51초</a>
</p>

<details>
<summary>서비스 홈 영상과 기능 안내 화면</summary>

[![FormMate 홈 미리보기](docs/assets/formmate-overview.gif)](docs/assets/formmate-overview.mp4)

![FormMate 기능 안내](docs/assets/features.png)

</details>

## 어떻게 동작하나요?

```mermaid
flowchart LR
    U[운동하는 사람] --> F[React 웹 화면]
    F --> P[MediaPipe 관절 추출]
    P --> M[불균형 지표 계산]
    M --> F
    F --> A[Spring Boot API]
    A --> D[(PostgreSQL)]
    F <-->|요청·메시지·연결 신호| W[WebSocket]
    W <--> A
    F <-->|WebRTC 영상통화| T[트레이너]
```

자세 분석은 **MediaPipe 관절 추출 + 종목별 지표 계산**으로 구성됩니다. 생성형 AI가 모든 결과를 판단하는 방식은 아니며, 현재 기본 분석 피드백은 템플릿 기반입니다. 구현 상세와 검증 범위는 아래 문서에서 확인할 수 있습니다.

- [분석 API](docs/api/02-analysis.md) · [AI 피드백 명세](docs/api/10-ai-feedback.md)
- [실제 영상 측정 확인 결과 및 알려진 한계](docs/plan/measure-check.md)

> 자세 분석은 운동을 돕기 위한 참고 정보입니다. 촬영 각도와 인식 품질에 영향을 받으며, 기존의 지속적인 기울기를 놓칠 수 있는 등 검증 문서에 기록된 한계가 있습니다. 의료적 진단이나 부상 예방 효과가 검증된 서비스는 아닙니다.

## 기술 구성

| 영역 | 사용 기술 |
| --- | --- |
| 웹 | React 19, TypeScript, Vite, Tailwind CSS |
| 자세 분석 | MediaPipe Tasks Vision, 브라우저 영상 처리, 종목별 불균형 지표 |
| 서버 | Java 21, Spring Boot, Spring Security, Spring Data JPA |
| 데이터 | PostgreSQL, Flyway |
| 실시간 통신 | WebSocket, WebRTC, STUN/TURN |

## 저장소 구조

```text
frontend/     React 웹 화면 · 자세 분석 · 서버 연결
backend/      Spring Boot API · 데이터베이스 · 실시간 통신
prototype/    자세 측정 프로토타입
docs/
  api/        기능별 API 명세
  plan/       구현 계획 및 검증 기록
  assets/     서비스 이미지 및 시연 자료
```

## 로컬에서 실행하기

**웹 체험 모드**는 Node.js 22 이상과 pnpm으로 실행할 수 있습니다.

```bash
cd frontend
pnpm install
pnpm dev
```

브라우저에서 `http://localhost:5173`을 엽니다. `VITE_API_BASE_URL`이 없는 체험 모드에서는 예시 데이터와 모의 응답을 사용합니다. 실제 회원·트레이너 간 통화나 서버 저장을 검증한 것으로 해석하지 않습니다.

**서버 연결 모드**는 Java 21과 PostgreSQL이 필요합니다. 환경 변수와 실행 절차는 각 구성요소 문서를 따릅니다. 비밀키와 실제 계정 정보는 커밋하지 않습니다.

- [웹 실행 및 환경 설정](frontend/README.md)
- [서버 실행 및 환경 설정](backend/README.md)
- [요구사항](docs/requirements.md) · [전체 API 명세](docs/api/README.md)

```bash
# frontend/
pnpm typecheck
pnpm test
pnpm build

# backend/ — 테스트용 Docker 환경 필요
./gradlew test
```

[서비스 바로가기](https://samgim.finel.co.kr/) · [문의하기](mailto:teamformmate@gmail.com)

## TEAM 23 · 삼김

세종대학교 2026 AI 해커톤 · FormMate 개발팀

<table align="center">
<tr>
<td align="center" width="220"><a href="https://github.com/hapdaypy"><img src="https://github.com/hapdaypy.png?size=200" alt="김민욱 GitHub 프로필" width="100" height="100" /><br /><strong>김민욱</strong><br />@hapdaypy</a></td>
<td align="center" width="220"><a href="https://github.com/Banghun"><img src="https://github.com/Banghun.png?size=200" alt="김병훈 GitHub 프로필" width="100" height="100" /><br /><strong>김병훈</strong><br />@Banghun</a></td>
<td align="center" width="220"><a href="https://github.com/chanbonggg"><img src="https://github.com/chanbonggg.png?size=200" alt="김찬영 GitHub 프로필" width="100" height="100" /><br /><strong>김찬영</strong><br />@chanbonggg</a></td>
</tr>
</table>
