// 탈퇴할 때 지우는 것과 남는 것. 탈퇴 화면과 탈퇴 안내 페이지가 함께 써요. docs/api/08-account.md의 탈퇴 표와 같아야 해요.
import type { SignRole } from './store'

export const deletedItems: Record<SignRole, string[]> = {
  MEMBER: [
    '이메일, 이름, 비밀번호, 카카오 연결',
    '측정 결과와 통증 기록',
    '채팅과 보낸 영상. 트레이너의 화면에서도 사라져요',
    '통화 요청, 통화 기록, 남긴 리뷰',
    '남은 크레딧과 충전·사용 이력. 남은 크레딧은 돌려받을 수 없어요',
  ],
  TRAINER: [
    '이메일, 이름, 비밀번호, 카카오 연결',
    '프로필, 전문 종목, 사진',
    '채팅과 회원이 보낸 영상. 회원의 화면에서도 사라져요',
    '통화 요청, 통화 기록, 받은 리뷰',
    '모은 크레딧과 적립 이력. 답변을 기다리던 크레딧은 회원에게 돌아가요',
  ],
}
const suspended = '이용이 정지된 계정이었다면 다시 가입하지 못하게 하는 정보를 남은 정지 기간(기한이 없으면 1년) 동안 보관해요'
const report = '처리 중인 신고는 끝날 때까지 최대 90일 동안 보관해요'
export const keptItems: Record<SignRole, string[]> = {
  MEMBER: ['트레이너에게 쌓인 크레딧은 누구인지 알 수 없게 금액만 남아요', report, suspended],
  TRAINER: ['신청서로 낸 자격 서류는 7일 안에 지워요', '회원의 측정 결과는 회원의 기록이라 그대로 남아요', report, suspended],
}
