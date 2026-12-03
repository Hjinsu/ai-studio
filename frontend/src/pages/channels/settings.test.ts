import { describe, expect, it } from 'vitest'
import { DEFAULT_SETTINGS, REAL_MEDIA_DEFAULTS, diffSettings, realMediaLabel, realMediaOf, withRealMedia } from './settings'

describe('real media channel options', () => {
  it('defaults to subtitles off and cinematic comedy when unset', () => {
    expect(realMediaOf('')).toEqual(REAL_MEDIA_DEFAULTS)
    expect(realMediaOf('{"imageModel":"draft"}')).toEqual(REAL_MEDIA_DEFAULTS)
    expect(realMediaLabel(DEFAULT_SETTINGS)).toBe('자체 자막 꺼짐 · 오디오 시네마틱 코미디')
  })

  it('writes only the realMedia key and keeps other provider options', () => {
    const json = withRealMedia('{"imageModel":"draft"}', { subtitlesEnabled: true, audioStyle: 'CALM_EXPLAINER' })
    expect(JSON.parse(json)).toEqual({ imageModel: 'draft', realMedia: { subtitlesEnabled: true, audioStyle: 'CALM_EXPLAINER' } })
    expect(realMediaOf(json)).toEqual({ subtitlesEnabled: true, audioStyle: 'CALM_EXPLAINER', contentStrategy: null })
  })

  it('preserves creative settings when toggling subtitles', () => {
    const json = withRealMedia('{"realMedia":{"humorIntensity":4,"visualStyle":"HAND_DRAWN"}}',
      { subtitlesEnabled: true, audioStyle: 'CINEMATIC_COMEDY' })
    expect(JSON.parse(json).realMedia).toEqual({
      humorIntensity: 4, visualStyle: 'HAND_DRAWN', subtitlesEnabled: true, audioStyle: 'CINEMATIC_COMEDY',
    })
  })

  it('disables structured editing while the advanced JSON is invalid', () => {
    expect(realMediaOf('{broken')).toBeUndefined()
    expect(realMediaOf('[1,2]')).toBeUndefined()
  })

  it('shows the real media change in the revision diff', () => {
    const after = { ...DEFAULT_SETTINGS, providerOptions: { realMedia: { subtitlesEnabled: true, audioStyle: 'CINEMATIC_COMEDY' } } }
    expect(diffSettings(DEFAULT_SETTINGS, after)).toContainEqual({
      field: '실제 미디어 제작',
      before: '자체 자막 꺼짐 · 오디오 시네마틱 코미디',
      after: '자체 자막 켜짐 · 오디오 시네마틱 코미디',
    })
  })
})

describe('fixed content strategy option', () => {
  it('binds and unbinds the IFNOVA strategy without touching other options', () => {
    const bound = withRealMedia('{"realMedia":{"humorIntensity":4}}',
      { subtitlesEnabled: false, audioStyle: 'CINEMATIC_COMEDY', contentStrategy: 'ifnova' })
    expect(JSON.parse(bound).realMedia).toEqual({ humorIntensity: 4, subtitlesEnabled: false, audioStyle: 'CINEMATIC_COMEDY', contentStrategy: 'ifnova' })
    expect(realMediaOf(bound)?.contentStrategy).toBe('ifnova')
    const unbound = withRealMedia(bound, { subtitlesEnabled: false, audioStyle: 'CINEMATIC_COMEDY', contentStrategy: null })
    expect(JSON.parse(unbound).realMedia).not.toHaveProperty('contentStrategy')
    const after = { ...DEFAULT_SETTINGS, providerOptions: JSON.parse(bound) }
    expect(realMediaLabel(after)).toBe('자체 자막 꺼짐 · 오디오 시네마틱 코미디 · 전략 IFNOVA 과학 코미디(영어, 글로벌)')
  })
})
