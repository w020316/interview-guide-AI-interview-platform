import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

const workspaceCss = readFileSync(resolve(process.cwd(), 'src/styles/workspace.css'), 'utf8')

describe('shared workspace form labels', () => {
  it('keeps checkbox labels out of the stacked field-label rule', () => {
    expect(workspaceCss).toMatch(/\.field-row\s*>\s*label:not\(\.remember-me\):not\(\.agree-terms\)/)
    expect(workspaceCss).toMatch(/\.field\s*>\s*label/)
  })
})
