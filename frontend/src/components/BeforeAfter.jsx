import { useEffect, useRef, useState } from 'react'
import { api } from '../api'
import DamagePhoto from './DamagePhoto'

const RESULTS = {
  LOOKS_FIXED: { title: '✓ Looks fixed in the photo', style: 'border-emerald-200 bg-emerald-50 text-emerald-900' },
  STILL_VISIBLE: { title: '⚠ The damage may still be visible', style: 'border-amber-300 bg-amber-50 text-amber-900' },
  UNCLEAR: { title: "? Can't tell from the photo", style: 'border-slate-200 bg-slate-50 text-slate-800' },
  FAILED: { title: "The AI couldn't check this photo", style: 'border-slate-200 bg-slate-50 text-slate-800' },
}

// Before/after check: the tenant's photo next to the landlord's photo of the finished repair,
// with Muse Spark's verdict. It's only a hint; people still decide.
// While the AI works, it asks the page to refresh every few seconds (onRefresh).
export function BeforeAfter({ requestId, hasBeforePhoto, damagePhrase, damageSegmentation, check, onRefresh, forLandlord }) {
  const processing = check.result === 'PROCESSING'
  useEffect(() => {
    if (!processing) return
    const timer = setInterval(onRefresh, 4000)
    return () => clearInterval(timer)
  }, [processing, onRefresh])

  const result = RESULTS[check.result]
  return (
    <div className="mt-3 rounded-lg border border-slate-200 p-3">
      <p className="text-xs font-semibold uppercase tracking-wide text-slate-500">Before and after</p>
      <div className="flex flex-wrap gap-4">
        {hasBeforePhoto && (
          <figure>
            <DamagePhoto src={api.photoUrl(requestId)} segmentation={damageSegmentation} phrase={damagePhrase} alt="Before: the tenant's photo" />
            <figcaption className="mt-1 text-xs text-slate-500">Before (tenant)</figcaption>
          </figure>
        )}
        <figure>
          <DamagePhoto src={api.afterPhotoUrl(requestId)} segmentation={check.segmentation} phrase={damagePhrase} alt="After: the finished repair" />
          <figcaption className="mt-1 text-xs text-slate-500">After (landlord)</figcaption>
        </figure>
      </div>

      {processing ? (
        <p className="mt-3 inline-flex items-center gap-2 text-sm text-indigo-700">
          <span className="h-3 w-3 animate-spin rounded-full border-2 border-indigo-200 border-t-indigo-600" />
          Muse Spark is comparing the photos…
        </p>
      ) : result && (
        <div className={`mt-3 rounded-lg border p-3 text-sm ${result.style}`}>
          <p className="font-semibold">{result.title}</p>
          {check.reason && <p className="mt-0.5">{check.reason}</p>}
          {check.result === 'FAILED' && forLandlord && <p className="mt-0.5">Add the photo again to retry.</p>}
          <p className="mt-1 text-xs opacity-75">AI check by Muse Spark: a hint, not a decision.</p>
        </div>
      )}
    </div>
  )
}

// Landlord: add (or replace) the photo of the finished repair on a job marked fixed
export function AfterPhotoButton({ workOrder: w, onChanged }) {
  const input = useRef(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)

  async function upload(file) {
    if (!file) return
    setBusy(true)
    setError(null)
    try {
      await api.addAfterPhoto(w.requestId, file)
      onChanged()
    } catch (err) {
      setError(err.message)
    } finally {
      setBusy(false)
      input.current.value = ''
    }
  }

  return (
    <div className="mt-4 border-t border-slate-100 pt-4">
      <input ref={input} type="file" accept="image/jpeg,image/png,image/webp,image/gif" className="hidden"
        onChange={(e) => upload(e.target.files[0])} />
      <button type="button" onClick={() => input.current.click()} disabled={busy || w.afterPhoto?.result === 'PROCESSING'}
        className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50">
        {busy ? 'Uploading…' : w.afterPhoto ? '📷 Replace after photo' : '📷 Add after photo'}
      </button>
      {!w.afterPhoto && (
        <span className="ml-3 text-xs text-slate-500">A photo of the finished repair. The AI compares it with the tenant's photo.</span>
      )}
      {error && <p className="mt-2 text-sm text-rose-600">{error}</p>}
    </div>
  )
}
