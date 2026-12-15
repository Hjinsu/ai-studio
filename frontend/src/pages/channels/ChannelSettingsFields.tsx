import { AnimationFields } from './AnimationFields'
import { FormField, FormSection, Input, Select, Textarea } from '../../ui/Form'
import { AUDIO_STYLES, CHANNEL_PROMPT_STAGES, CONTENT_STRATEGIES, channelPromptsOf, withChannelPrompts, minutes, realMediaOf, withRealMedia, type RealMediaOptions, type SettingsDraft } from './settings'

/**
 * 채널 설정 입력(관련 설정별 그룹 + 의미 설명). 채널 생성과 새 설정 버전에서 같이 쓴다(ADR-034, 039).
 */
export function ChannelSettingsFields({
  draft,
  onChange,
  errors,
}: {
  draft: SettingsDraft
  onChange: (draft: SettingsDraft) => void
  errors: Record<string, string>
}) {
  const set = <K extends keyof SettingsDraft>(key: K, value: SettingsDraft[K]) => onChange({ ...draft, [key]: value })
  const prompts = channelPromptsOf(draft.providerOptions)
  const realMedia = realMediaOf(draft.providerOptions)
  const setRealMedia = (options: RealMediaOptions) => set('providerOptions', withRealMedia(draft.providerOptions, options))
  const seconds = (value: string) => (/^\d+$/.test(value) ? minutes(Number(value)) : '')
  return (
    <div className="grid gap-6">
      <AnimationFields draft={draft} onChange={onChange} />
      <FormSection title="콘텐츠 방향" description="제작 단계에서 주제 선정과 대본 작성의 기준으로 쓰는 설명입니다.">
        <FormField label="콘텐츠 전략" optional hint="채널이 다루는 주제와 접근 방식. 예: 일상 속 물리 현상을 실험으로 설명" error={errors.contentStrategy}>
          <Textarea maxLength={2000} value={draft.contentStrategy} onChange={(e) => set('contentStrategy', e.target.value)} />
        </FormField>
        <FormField label="타깃 시청자" optional hint="누구를 위한 영상인지. 예: 과학에 관심 있는 중고등학생" error={errors.targetAudience}>
          <Input maxLength={500} value={draft.targetAudience} onChange={(e) => set('targetAudience', e.target.value)} />
        </FormField>
      </FormSection>
      <FormSection title="제작 스타일" description="음성과 화면 연출의 기본 톤입니다.">
        <FormField label="내레이션 스타일" optional hint="말투와 속도. 예: 차분하고 또박또박, 질문으로 시작" error={errors.narrationStyle}>
          <Input maxLength={500} value={draft.narrationStyle} onChange={(e) => set('narrationStyle', e.target.value)} />
        </FormField>
        <FormField label="시각 스타일" optional hint="화면 구성과 그림체. 예: 단순한 도식과 실험 사진 위주" error={errors.visualStyle}>
          <Input maxLength={500} value={draft.visualStyle} onChange={(e) => set('visualStyle', e.target.value)} />
        </FormField>
      </FormSection>
      <FormSection title="영상 길이" description="제작할 영상의 기본 유형과 유형별 목표 길이 범위입니다. 기본 유형은 제작 시 처음 선택되는 값일 뿐입니다.">
        <FormField label="기본 콘텐츠 유형">
          <Select value={draft.defaultContentType} onChange={(e) => set('defaultContentType', e.target.value as SettingsDraft['defaultContentType'])}>
            <option value="SHORTS">쇼츠</option>
            <option value="LONGFORM">롱폼</option>
          </Select>
        </FormField>
        <div className="grid gap-4 sm:grid-cols-2">
          <FormField label="쇼츠 최소 길이(초)" hint="1~180초" error={errors.shortsMinSeconds}>
            <Input inputMode="numeric" value={draft.shortsMin} onChange={(e) => set('shortsMin', e.target.value)} required />
          </FormField>
          <FormField label="쇼츠 최대 길이(초)" hint="1~180초" error={errors.shortsMaxSeconds}>
            <Input inputMode="numeric" value={draft.shortsMax} onChange={(e) => set('shortsMax', e.target.value)} required />
          </FormField>
          <FormField label="롱폼 최소 길이(초)" hint={seconds(draft.longMin) || '60~14,400초'} error={errors.longformMinSeconds}>
            <Input inputMode="numeric" value={draft.longMin} onChange={(e) => set('longMin', e.target.value)} required />
          </FormField>
          <FormField label="롱폼 최대 길이(초)" hint={seconds(draft.longMax) || '60~14,400초'} error={errors.longformMaxSeconds}>
            <Input inputMode="numeric" value={draft.longMax} onChange={(e) => set('longMax', e.target.value)} required />
          </FormField>
        </div>
      </FormSection>
      <FormSection title="공개 설정">
        <label className="flex items-start gap-2.5 text-base">
          <input
            type="checkbox"
            className="mt-1 size-4 accent-[var(--c-primary)]"
            checked={draft.syntheticDisclosureDefault}
            onChange={(e) => set('syntheticDisclosureDefault', e.target.checked)}
          />
          <span>
            합성 콘텐츠 고지를 기본으로 선택
            <span className="block text-sm text-muted">
              AI로 만든 음성·영상임을 알리는 표시의 초기값입니다. 영상마다 실제 고지 여부를 다시 판단하며 이 값이 그 판단을 대신하지 않습니다.
            </span>
          </span>
        </label>
      </FormSection>
      <FormSection
        title="실제 미디어 제작"
        description="AI 음성·이미지·동영상으로 만드는 영상의 채널 옵션입니다. 제작 요청을 만들 때의 값이 그 요청에 고정됩니다."
      >
        {realMedia === undefined ? (
          <p className="text-sm text-warning">고급 설정의 JSON 형식이 올바르지 않아 이 항목을 바꿀 수 없습니다. JSON을 먼저 고치세요.</p>
        ) : (
          <>
            <label className="flex items-start gap-2.5 text-base">
              <input
                type="checkbox"
                className="mt-1 size-4 accent-[var(--c-primary)]"
                checked={realMedia.subtitlesEnabled}
                onChange={(e) => setRealMedia({ ...realMedia, subtitlesEnabled: e.target.checked })}
              />
              <span>
                자체 자막 넣기
                <span className="block text-sm text-muted">
                  기본은 꺼짐입니다. 끄면 자막 파일을 만들지 않고 영상에 자막을 입히지 않습니다. 이전 방식의 영상은 기존 자막 설정을 그대로 씁니다.
                </span>
              </span>
            </label>
            <FormField label="오디오 스타일" hint="내레이션 말투와 배경음·효과음 선택의 기준입니다.">
              <Select value={realMedia.audioStyle} onChange={(e) => setRealMedia({ ...realMedia, audioStyle: e.target.value })}>
                {AUDIO_STYLES.map((style) => (
                  <option key={style.value} value={style.value}>
                    {style.label}
                  </option>
                ))}
                {!AUDIO_STYLES.some((style) => style.value === realMedia.audioStyle) && (
                  <option value={realMedia.audioStyle}>{realMedia.audioStyle}</option>
                )}
              </Select>
            </FormField>
            <FormField label="콘텐츠 전략" hint="채널에 고정할 제작 전략입니다. 소재 발굴부터 검수까지 AI 작업 지시에 자동으로 포함되며, 제작 요청을 만들 때의 최종 지시문이 그 요청에 고정됩니다. IFNOVA 전략은 채널 언어 en-US와 기본 유형 쇼츠에서만 저장됩니다(서버가 검증)." error={errors["providerOptions.realMedia.contentStrategy"]}>
              <Select value={realMedia.contentStrategy ?? ''}
                onChange={(e) => setRealMedia({ ...realMedia, contentStrategy: e.target.value === '' ? null : e.target.value })}>
                <option value="">사용 안 함(기본 지시)</option>
                {CONTENT_STRATEGIES.map((strategy) => (
                  <option key={strategy.value} value={strategy.value}>
                    {strategy.label}
                  </option>
                ))}
              </Select>
            </FormField>
          </>
        )}
      </FormSection>
      <FormSection title="채널 프롬프트" description="작성자와 검수자가 함께 적용합니다. 저장 후 시작한 요청부터 적용됩니다.">
        {prompts === undefined ? (
          <p className="text-sm text-warning">고급 설정의 JSON 형식을 먼저 수정하세요.</p>
        ) : (
          <>
            <FormField label="채널 공통 창작 지침" optional error={errors['providerOptions.channelPrompts']}>
              <Textarea maxLength={4000} value={prompts.common}
                onChange={(e) => set('providerOptions', withChannelPrompts(draft.providerOptions, { ...prompts, common: e.target.value }))} />
            </FormField>
            {CHANNEL_PROMPT_STAGES.map(({ key, label }) => {
              const stage = prompts.stages[key] ?? { mode: 'APPEND', text: '' }
              return (
                <div className="grid gap-2.5" key={key}>
                  <FormField label={label + ' 지침 적용 방식'}>
                    <Select value={stage.mode} onChange={(e) => {
                      const mode = e.target.value === 'OVERRIDE' ? 'OVERRIDE' : 'APPEND'
                      set('providerOptions', withChannelPrompts(draft.providerOptions, {
                        ...prompts, stages: { ...prompts.stages, [key]: { ...stage, mode } },
                      }))
                    }}>
                      <option value="APPEND">기본 전문가 지침에 추가</option>
                      <option value="OVERRIDE">단계별 창작 지침 재정의</option>
                    </Select>
                  </FormField>
                  <FormField label={label + ' 창작 지침'} optional hint="비워 두면 기본 지침을 상속합니다. 시스템 규칙과 출력 계약은 항상 적용됩니다.">
                    <Textarea maxLength={4000} value={stage.text}
                      onChange={(e) => set('providerOptions', withChannelPrompts(draft.providerOptions, {
                        ...prompts, stages: { ...prompts.stages, [key]: { ...stage, text: e.target.value } },
                      }))} />
                  </FormField>
                </div>
              )
            })}
          </>
        )}
      </FormSection>
      <FormSection title="고급" description="이미지·음성을 만드는 AI 서비스에 넘길 설정입니다. API 키 같은 비밀값은 넣지 마세요.">
        <FormField label="AI 서비스 설정(JSON)" optional hint='예: {"imageModel": "draft"}' error={errors.providerOptions}>
          <Textarea className="font-mono text-sm" value={draft.providerOptions} onChange={(e) => set('providerOptions', e.target.value)} />
        </FormField>
      </FormSection>
    </div>
  )
}
