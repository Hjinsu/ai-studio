import preset from '../../../../docs/v2/channel-presets/ifnova-2d-prompts.json'
import { FormField, FormSection, Input, Select, Textarea } from '../../ui/Form'
import type { SettingsDraft } from './settings'

const klein = 'blackforestlabs/flux-3/klein/'
const defaults = {
  mode: 'PANTOMIME', contentType: 'SHORTS', width: 1280, height: 720, fps: 30,
  imageModel: klein + 'text-to-image', videoModel: 'fal-ai/longcat-video/distilled/image-to-video/720p',
  alternatives: [], channel: preset.channel, character: { ...preset.character, id: 'NOVA', version: '1.1' },
}
const stages = { common: '공통', image: '이미지', video: '영상', edit: '편집', audio: '음향', vision: '시각 검수' }

export function AnimationFields({ draft, onChange }: { draft: SettingsDraft; onChange: (next: SettingsDraft) => void }) {
  let options
  try {
    options = JSON.parse(draft.providerOptions.trim() || '{}')
  } catch {
    return null
  }
  if (!options || Array.isArray(options) || typeof options !== 'object') return null
  const current: typeof defaults | undefined = options.animation
  const save = (animation?: typeof defaults) => {
    const next = { ...options, animation }
    if (animation) next.realMedia = { ...options.realMedia, subtitlesEnabled: false }
    onChange({ ...draft, ...(animation ? { defaultContentType: 'SHORTS' as const } : {}),
      providerOptions: JSON.stringify(next, null, 2) })
  }
  return (
    <FormSection title="자동 제작" description="예산 정책에서 채널별 쇼츠 영상 한도와 기간 예산을 설정하세요. 새 요청에는 현재 설정과 영상 한도가 고정됩니다.">
      <FormField label="제작 모드" hint="무언극은 쇼츠 · v2-media-3으로 요청하세요. 음성 합성과 자막 없이 행동에 맞춰 효과음과 음악을 편집합니다.">
        <Select value={current ? 'PANTOMIME' : 'NARRATION'} onChange={e => save(e.target.value === 'PANTOMIME' ? defaults : undefined)}>
          <option value="NARRATION">내레이션</option>
          <option value="PANTOMIME">무언극 · IFNOVA 2D</option>
        </Select>
      </FormField>
      {current?.channel && current.character && <>
        <FormField label="영상 규격">
          <Select value={current.width} onChange={e => save({ ...current, ...(e.target.value === '1280'
            ? { width: 1280, height: 720 } : { width: 1920, height: 1080 }) })}>
            <option value="1280">1280 × 720 · 30 fps</option>
            <option value="1920">1920 × 1080 · 30 fps</option>
          </Select>
        </FormField>
        <FormField label="이미지 모델" hint="Edit은 승인된 참조 이미지가 필요합니다.">
          <Select value={current.imageModel} onChange={e => save({ ...current, imageModel: e.target.value })}>
            <option value={klein + 'text-to-image'}>FLUX.3 Klein Text</option>
            <option value={klein + 'edit-image'}>FLUX.3 Klein Edit</option>
          </Select>
        </FormField>
        <FormField label="영상 모델" hint="자동 대체 모델 없음">
          <Input readOnly value="LongCat Distilled I2V · 720p" />
        </FormField>
        {(['id', 'name', 'version', 'prompt'] as const).map(key => (
          <FormField key={key} label={{ id: '승인 참조 캐릭터 ID', name: '캐릭터', version: '캐릭터 버전', prompt: '캐릭터 고정 문구' }[key]}>
            <Textarea value={current.character[key]} onChange={e => save({ ...current,
              character: { ...current.character, [key]: e.target.value } })} />
          </FormField>
        ))}
        {(Object.keys(stages) as Array<keyof typeof stages>).map(key => (
          <FormField key={key} label={stages[key] + ' 프롬프트'}>
            <Textarea value={current.channel[key]} onChange={e => save({ ...current,
              channel: { ...current.channel, [key]: e.target.value } })} />
          </FormField>
        ))}
      </>}
    </FormSection>
  )
}
