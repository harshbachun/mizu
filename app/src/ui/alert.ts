export interface AlertAction {
  label: string
  /** 'cancel' dismisses; 'default' is the primary, tinted action. */
  role: 'cancel' | 'default'
  run?: () => void
}

export interface AlertOptions {
  title: string
  message: string
  actions: AlertAction[]
}

/**
 * iOS-style alert inside the phone screen: modal, dims the content behind,
 * materialises from slightly larger, and blocks every other input while open.
 * Enter confirms, Escape cancels; on a controller, A confirms and B cancels.
 */
export class Alert {
  private scrim: HTMLDivElement
  private box: HTMLDivElement
  private titleEl: HTMLHeadingElement
  private msgEl: HTMLParagraphElement
  private row: HTMLDivElement
  private current: AlertOptions | null = null
  private returnFocus: Element | null = null
  private reduce = window.matchMedia('(prefers-reduced-motion: reduce)')

  constructor(host: HTMLElement) {
    this.scrim = document.createElement('div')
    this.scrim.className = 'alert-scrim'
    this.scrim.hidden = true
    this.box = document.createElement('div')
    this.box.className = 'alert glass'
    this.box.setAttribute('role', 'alertdialog')
    this.box.setAttribute('aria-modal', 'true')
    this.box.setAttribute('aria-labelledby', 'alertTitle')
    this.box.setAttribute('aria-describedby', 'alertMsg')
    this.titleEl = document.createElement('h2')
    this.titleEl.id = 'alertTitle'
    this.msgEl = document.createElement('p')
    this.msgEl.id = 'alertMsg'
    this.row = document.createElement('div')
    this.row.className = 'alert-actions'
    this.box.append(this.titleEl, this.msgEl, this.row)
    this.scrim.append(this.box)
    host.append(this.scrim)

    // Capture phase so the app never sees keys while the alert is up
    window.addEventListener(
      'keydown',
      (e) => {
        if (!this.current) return
        e.stopImmediatePropagation()
        if (e.key === 'Escape') { e.preventDefault(); this.choose('cancel') }
        else if (e.key === 'Enter') { e.preventDefault(); this.choose('default') }
        else if (e.key === 'Tab') this.trapFocus(e)
        else if (e.code !== 'Space') e.preventDefault()
      },
      true,
    )
    window.addEventListener('keyup', (e) => { if (this.current) e.stopImmediatePropagation() }, true)
  }

  get open() {
    return this.current !== null
  }

  show(opts: AlertOptions) {
    if (this.current) return
    this.current = opts
    // Reopened mid fade-out: focus is still on the old alert's button; keep the original target
    if (!this.scrim.contains(document.activeElement)) this.returnFocus = document.activeElement
    this.titleEl.textContent = opts.title
    this.msgEl.textContent = opts.message
    this.row.replaceChildren(
      ...opts.actions.map((a) => {
        const b = document.createElement('button')
        b.type = 'button'
        b.textContent = a.label
        b.className = `alert-btn ${a.role}`
        b.addEventListener('click', () => this.choose(a.role))
        return b
      }),
    )
    this.scrim.hidden = false
    if (!this.reduce.matches) {
      this.scrim.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 220, easing: 'ease-out' })
      this.box.animate(
        [
          { opacity: 0, transform: 'scale(1.12)', filter: 'blur(8px)' },
          { opacity: 1, transform: 'scale(1)', filter: 'blur(0)' },
        ],
        { duration: 320, easing: 'cubic-bezier(0.2, 0.9, 0.25, 1)' },
      )
    }
    this.row.querySelector<HTMLButtonElement>('.default')?.focus({ preventScroll: true })
  }

  /** Called by input sources that can't send key events (a gamepad). */
  choose(role: AlertAction['role']) {
    const opts = this.current
    if (!opts) return
    const action = opts.actions.find((a) => a.role === role)
    this.current = null
    const done = () => {
      // Reopened during the fade-out: the new alert owns the scrim now
      if (this.current) return
      this.scrim.hidden = true
      ;(this.returnFocus as HTMLElement | null)?.focus?.({ preventScroll: true })
    }
    if (this.reduce.matches) done()
    else {
      this.scrim.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 180, easing: 'ease-in' })
      this.box
        .animate([{ opacity: 1, transform: 'scale(1)' }, { opacity: 0, transform: 'scale(0.96)' }], { duration: 180, easing: 'ease-in' })
        .finished.then(done, done)
    }
    action?.run?.()
  }

  private trapFocus(e: KeyboardEvent) {
    const btns = [...this.row.querySelectorAll<HTMLButtonElement>('button')]
    const i = btns.indexOf(document.activeElement as HTMLButtonElement)
    e.preventDefault()
    btns[(i + (e.shiftKey ? -1 : 1) + btns.length) % btns.length]?.focus()
  }
}
