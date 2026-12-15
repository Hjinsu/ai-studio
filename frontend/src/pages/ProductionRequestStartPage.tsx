import { useState, type FormEvent } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import { Clapperboard } from 'lucide-react'
import { assertSession } from '../api/http'
import { budgetControl, newIdempotencyKey } from '../api/admin'
import { useAllChannels } from '../api/useChannels'
import { useSessionMutation } from '../api/useSessionMutation'
import {
  createProductionRequest,
  DEFAULT_CANDIDATES,
  MAX_CANDIDATES,
  MIN_CANDIDATES,
  type ContentType,
  type CreateProductionRequest,
  type SelectionMode,
} from '../api/production'
import { spendingView } from '../lib/budget'
import { fieldErrors } from '../lib/errors'
import { CONTENT_TYPE, text } from '../lib/labels'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { ChannelSelect } from '../ui/ChannelSelect'
import { ConfirmDialog } from '../ui/Dialog'
import { FormField, FormSection, Select } from '../ui/Form'
import { PageHeader } from '../ui/PageHeader'
import { ErrorState, InlineNotice } from '../ui/States'
import { useToast } from '../ui/toast-context'
import { SELECTION_MODE } from './ProductionRequestLabels'

const COUNTS = Array.from({ length: MAX_CANDIDATES - MIN_CANDIDATES + 1 }, (_, i) => MIN_CANDIDATES + i)

type Pipeline = 'default' | 'v2-media-2' | 'v2-media-3'

/**
 * 제작 방식 설명(V2-05C-WHATIF). 실제·가짜 공급자 여부는 방식 이름이 아니라 서버의 운영 Worker 모드, 실행 정책(L1·L2),
 * 지출 허용으로 정해진다. 실제 영상 제작에 쓰는 방식은 v2-media-3 하나다.
 */
const PIPELINE: Record<Pipeline, { label: string; help: string; warn?: boolean }> = {
  'v2-media-3': {
    label: 'IFNOVA 영상 제작 · 대본 승인(v2-media-3)',
    help: '채널에서 설정한 내레이션 또는 무언극 모드로 제작합니다. 실제 공급자 호출 여부는 서버의 운영 Worker 모드와 실행 정책(L1·L2), 지출 허용에 따라 정해집니다. 가짜 공급자 모드 서버에서는 같은 방식이 가짜 공급자로만 실행됩니다.',
  },
  'v2-media-2': {
    label: '사용자 실행 Worker · 통합 검증용(v2-media-2)',
    help: '통합 검증용 방식입니다. 운영 Worker 실행 정책(L1·L2)으로 진행하는 실제 영상 제작 방식이 아닙니다.',
    warn: true,
  },
  default: {
    label: '기본 제작(v2-planning-1) · 실제 영상 제작에 쓰지 않음',
    help: '이전 단계의 기본 제작 경로입니다. 실제 AI·미디어 공급자 제작 경로가 아니어서 비용 단계에서 거부될 수 있습니다. IFNOVA 영상은 v2-media-3을 고르세요.',
    warn: true,
  },
}
const PIPELINE_ORDER: Pipeline[] = ['v2-media-3', 'v2-media-2', 'default']

/**
 * 제작 시작(V2-02). 채널과 소재 선정 방식만 고르면 서버가 제작 요청과 비용 한도를 먼저 고정한 뒤 소재를 발굴한다.
 * 비용이 발생할 수 있는 작업이므로 확인 대화상자를 거치며, 한 번의 시작 작업 동안 같은 멱등 키를 유지한다.
 */
export function ProductionRequestStartPage() {
  const navigate = useNavigate()
  const toast = useToast()
  const channels = useAllChannels()
  const control = useQuery({ queryKey: ['budget-control'], queryFn: budgetControl })
  const [params] = useSearchParams()
  const [channelId, setChannelId] = useState(params.get('channelId') ?? '')
  const [contentType, setContentType] = useState<ContentType>('SHORTS')
  const [mode, setMode] = useState<SelectionMode>('AUTO')
  const [count, setCount] = useState(DEFAULT_CANDIDATES)
  // 제작 방식은 미리 고르지 않는다: 기본 제작 경로를 실수로 고르지 않도록 사용자가 직접 선택한다.
  const [pipeline, setPipeline] = useState<Pipeline | ''>('')
  const [confirming, setConfirming] = useState(false)
  const [key, setKey] = useState(newIdempotencyKey)
  const [missingChannel, setMissingChannel] = useState(false)
  const [missingPipeline, setMissingPipeline] = useState(false)

  const start = useSessionMutation({
    mutationFn: (body: CreateProductionRequest) => createProductionRequest(key, body),
    onSuccess: (summary, _variables, generation) => {
      assertSession(generation)
      setConfirming(false)
      setKey(newIdempotencyKey())
      toast.success(_variables.pipelineVersion
        ? '제작 요청을 만들었습니다. Worker 실행 대기 상태는 요청 상세에 표시됩니다.'
        : '제작을 시작했습니다. 소재 발굴 결과를 이 화면에서 확인하세요.', generation)
      void navigate(`/production/${summary.id}`)
    },
  })

  const shorts = contentType === 'SHORTS'
  const body: CreateProductionRequest = shorts
    ? { channelId, contentType, selectionMode: mode, candidateCount: count,
        ...(pipeline === 'default' || pipeline === '' ? {} : { pipelineVersion: pipeline }) }
    : { channelId, contentType }
  const chosen = pipeline === '' ? null : PIPELINE[pipeline]
  const channelName = channels.data?.find((channel) => channel.id === channelId)?.name ?? ''
  const spending = control.data ? spendingView(control.data.spendingEnabled, control.data.consistency.status) : null
  const errors = fieldErrors(start.error)

  const submit = (event: FormEvent) => {
    event.preventDefault()
    const noPipeline = shorts && pipeline === ''
    setMissingChannel(!channelId)
    setMissingPipeline(noPipeline)
    if (!channelId || noPipeline) {
      return
    }
    start.reset()
    setConfirming(true)
  }

  return (
    <>
      <PageHeader
        title="제작 시작"
        description="채널을 고르면 채널 설정을 바탕으로 소재 후보를 발굴하고 평가합니다. 소재를 직접 입력하지 않아도 됩니다."
      />
      <div className="grid max-w-3xl gap-5">
        {spending?.blocked && (
          <InlineNotice tone="warning">
            현재 신규 지출이 차단되어 있습니다. 비용이 필요한 제작 단계는 실행할 수 없습니다.
          </InlineNotice>
        )}
        <Card>
          <form className="grid gap-6" onSubmit={submit} noValidate>
            <FormSection title="대상" description="제작 요청은 소재 발굴 전에 채널 설정과 비용 한도를 고정합니다.">
              <FormField
                label="채널"
                error={missingChannel && !channelId ? '채널을 선택하세요.' : errors.channelId}
              >
                <ChannelSelect
                  excludeArchived
                  value={channelId}
                  onChange={(value) => {
                    setChannelId(value)
                    setMissingChannel(false)
                  }}
                />
              </FormField>
              <FormField label="콘텐츠 유형" error={errors.contentType}>
                <Select value={contentType} onChange={(e) => setContentType(e.target.value as ContentType)}>
                  <option value="SHORTS">{text(CONTENT_TYPE, 'SHORTS')}</option>
                  <option value="LONGFORM">{text(CONTENT_TYPE, 'LONGFORM')}</option>
                </Select>
              </FormField>
            </FormSection>
            {shorts ? (
              <FormSection title="소재 발굴" description="후보를 만들고 중복·금지 소재·근거 없는 주장을 거른 뒤 6개 항목 100점 기준으로 평가합니다.">
                <FormField
                  label="제작 방식"
                  hint={chosen ? (chosen.warn ? undefined : chosen.help) : 'IFNOVA 영상 제작은 v2-media-3을 고르세요.'}
                  error={missingPipeline && pipeline === '' ? '제작 방식을 선택하세요.' : errors.pipelineVersion}
                >
                  <Select
                    value={pipeline}
                    onChange={(e) => {
                      setPipeline(e.target.value as Pipeline)
                      setMissingPipeline(false)
                    }}
                  >
                    <option value="" disabled>
                      제작 방식을 선택하세요
                    </option>
                    {PIPELINE_ORDER.map((value) => (
                      <option key={value} value={value}>
                        {PIPELINE[value].label}
                      </option>
                    ))}
                  </Select>
                </FormField>
                {chosen?.warn && (
                  <InlineNotice tone="warning">{chosen.help}</InlineNotice>
                )}
                <fieldset className="grid gap-2">
                  <legend className="mb-1 text-sm font-medium">선정 방식</legend>
                  {(['AUTO', 'MANUAL'] as const).map((value) => (
                    <label key={value} className="flex items-start gap-2.5 rounded-md border border-line px-3 py-2.5">
                      <input
                        type="radio"
                        name="selectionMode"
                        value={value}
                        checked={mode === value}
                        onChange={() => setMode(value)}
                        className="mt-1"
                      />
                      <span>
                        <span className="block font-medium">{SELECTION_MODE[value].text}</span>
                        <span className="block text-sm text-muted">{SELECTION_MODE[value].help}</span>
                      </span>
                    </label>
                  ))}
                </fieldset>
                <FormField label="후보 수" hint={`${MIN_CANDIDATES}~${MAX_CANDIDATES}개, 기본 ${DEFAULT_CANDIDATES}개`} error={errors.candidateCount}>
                  <Select value={String(count)} onChange={(e) => setCount(Number.parseInt(e.target.value, 10))}>
                    {COUNTS.map((value) => (
                      <option key={value} value={value}>
                        {value}개
                      </option>
                    ))}
                  </Select>
                </FormField>
              </FormSection>
            ) : (
              <InlineNotice>롱폼은 기존 고정 단계 경로로 제작하며 소재 발굴 옵션을 사용하지 않습니다.</InlineNotice>
            )}
            <div className="flex justify-end">
              <Button type="submit" variant="risk" icon={<Clapperboard aria-hidden className="size-4" />}>
                제작 시작…
              </Button>
            </div>
          </form>
        </Card>
      </div>
      <ConfirmDialog
        open={confirming}
        title="제작을 시작할까요?"
        confirmLabel="제작 시작"
        tone="risk"
        busy={start.isPending}
        onConfirm={() => start.mutate(body)}
        onCancel={() => setConfirming(false)}
      >
        <p>
          <strong>{channelName || '선택한 채널'}</strong>의 {text(CONTENT_TYPE, contentType)} 제작 요청을 만듭니다.
        </p>
        {shorts && chosen && <p className="text-sm">제작 방식: {chosen.label}</p>}
        {shorts && pipeline === 'default' && (
          <p className="text-sm">기본 제작은 실제 영상 제작 경로가 아닙니다. IFNOVA 영상은 v2-media-3으로 만드세요.</p>
        )}
        {shorts && pipeline !== 'default' && <p>소재 발굴은 사용자가 Worker를 실행하면 시작됩니다.</p>}
        {shorts && pipeline === 'v2-media-3' && (
          <p className="text-sm">서버에서 이 방식을 켠 경우에만 접수합니다. 채널의 제작 모드와 캐릭터 참조 파일은 지금 이 요청에 고정됩니다. 무언극은 음성 합성을 건너뜁니다.</p>
        )}
        {shorts && (
          <p className="text-sm">
            {SELECTION_MODE[mode].text} · 후보 {count}개
          </p>
        )}
        <p className="text-sm text-muted">
          모든 단계는 같은 제작 요청의 비용 한도 안에서만 실행됩니다. 실제 AI 서비스가 연동되면 유료 호출로 이어질 수 있습니다.
        </p>
        {start.error && <ErrorState error={start.error} compact />}
      </ConfirmDialog>
    </>
  )
}
