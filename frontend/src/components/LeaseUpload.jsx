import { useEffect, useRef, useState } from 'react'
import { api } from '../api'

const inputClass = 'w-full rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-200'

// One tenant's lease: which clauses the AI uses, uploading the real lease PDF, and reviewing what the AI found.
// onChange receives the owner's full, updated property list (like the rest of the Properties tab).
export default function LeaseSection({ tenant: t, onChange }) {
  const lease = t.lease
  const status = lease.latestUploadStatus
  const [doc, setDoc] = useState(null)
  const [reviewing, setReviewing] = useState(false)
  const [error, setError] = useState(null)
  const [uploading, setUploading] = useState(false)
  const fileInput = useRef(null)
  // Ignore details loaded for an older upload once a new one has started
  const current = doc && doc.id === lease.latestUploadId ? doc : null

  // Load the newest upload's details (clauses or error) whenever its status changes.
  // While the AI is reading, check again every few seconds; when it's done, refresh the property list.
  useEffect(() => {
    if (!status) return
    let cancelled = false
    let timer
    async function check() {
      try {
        const latest = await api.leaseDocument(t.inviteId)
        if (cancelled) return
        if (latest.status === 'PROCESSING') {
          timer = setTimeout(check, 4000)
        } else if (status === 'PROCESSING') {
          onChange(await api.properties())
        } else {
          setDoc(latest)
        }
      } catch (e) {
        if (!cancelled) setError(e.message)
      }
    }
    check()
    return () => { cancelled = true; clearTimeout(timer) }
  }, [status, lease.latestUploadId, t.inviteId, onChange])

  async function upload(e) {
    const file = e.target.files?.[0]
    e.target.value = ''
    if (!file) return
    setUploading(true)
    setError(null)
    try {
      await api.uploadLease(t.inviteId, file)
      onChange(await api.properties())
    } catch (err) {
      setError(err.message)
    } finally {
      setUploading(false)
    }
  }

  return (
    <div className="mt-2 border-t border-slate-200 pt-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-xs text-slate-600">
          <span className="font-semibold">Lease clauses the AI uses:</span>{' '}
          {lease.usesUploadedLease
            ? <span className="text-emerald-700">from the uploaded lease ✓</span>
            : <span>LeasePilot's standard repair clauses</span>}
        </p>
        {status !== 'PROCESSING' && (
          <>
            <button onClick={() => fileInput.current?.click()} disabled={uploading}
              className="text-xs font-semibold text-indigo-600 hover:text-indigo-800 disabled:opacity-50">
              {uploading ? 'Uploading…' : lease.usesUploadedLease ? 'Upload a newer lease (PDF)' : '📄 Upload lease (PDF)'}
            </button>
            <input ref={fileInput} type="file" accept="application/pdf,.pdf" className="hidden" onChange={upload} />
          </>
        )}
      </div>

      {status === 'PROCESSING' && (
        <p className="mt-2 inline-flex items-center gap-2 text-xs font-medium text-indigo-700">
          <span className="h-3 w-3 animate-spin rounded-full border-2 border-indigo-200 border-t-indigo-600" />
          The AI is reading {lease.latestUploadFileName}…
        </p>
      )}

      {current && (current.status === 'NO_CLAUSES' || current.status === 'FAILED') && (
        <p className="mt-2 rounded-md bg-amber-50 p-2 text-xs text-amber-800">{current.fileName}: {current.error}</p>
      )}

      {current?.status === 'READY_FOR_REVIEW' && !reviewing && (
        <div className="mt-2 flex flex-wrap items-center gap-3 rounded-md bg-indigo-50 p-2 text-xs text-indigo-900">
          <span>The AI found {current.clauses.length} repair {current.clauses.length === 1 ? 'clause' : 'clauses'} in {current.fileName}. They aren't used until you approve them.</span>
          <button onClick={() => setReviewing(true)} className="rounded-md bg-indigo-600 px-3 py-1 font-semibold text-white hover:bg-indigo-700">
            Review clauses
          </button>
        </div>
      )}

      {current?.status === 'READY_FOR_REVIEW' && reviewing && (
        <LeaseReview document={current} onCancel={() => setReviewing(false)}
          onApplied={async () => { setReviewing(false); onChange(await api.properties()) }} />
      )}

      {error && <p className="mt-1 text-xs text-rose-600">{error}</p>}
    </div>
  )
}

// The owner checks the clauses against the PDF, fixes or removes any, then approves them
function LeaseReview({ document: doc, onCancel, onApplied }) {
  const [clauses, setClauses] = useState(doc.clauses)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState(null)

  function change(index, field, value) {
    setClauses(clauses.map((c, i) => (i === index ? { ...c, [field]: value } : c)))
  }

  async function apply() {
    setBusy(true)
    setError(null)
    try {
      await api.applyLease(doc.id, clauses)
      await onApplied()
    } catch (e) {
      setError(e.message)
      setBusy(false)
    }
  }

  return (
    <div className="mt-3 rounded-xl border border-indigo-100 bg-white p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h4 className="text-sm font-semibold">Repair clauses found in {doc.fileName}</h4>
        <a href={`/api/manager/lease-documents/${doc.id}/file`} target="_blank" rel="noreferrer"
          className="text-xs font-semibold text-indigo-600 hover:text-indigo-800">Open the PDF ↗</a>
      </div>
      <p className="mt-1 text-xs text-slate-500">
        Check each clause against the PDF. Fix anything the AI misread, and remove clauses that don't belong.
        The AI agent will use exactly these to decide who is responsible for a repair.
      </p>

      <ul className="mt-3 space-y-3">
        {clauses.map((c, i) => (
          <li key={i} className="rounded-lg border border-slate-200 p-3">
            <div className="flex gap-2">
              <input value={c.number} onChange={(e) => change(i, 'number', e.target.value)} aria-label="Clause number"
                className={`${inputClass} max-w-24`} />
              <input value={c.title} onChange={(e) => change(i, 'title', e.target.value)} aria-label="Clause title"
                className={inputClass} />
              <button onClick={() => setClauses(clauses.filter((_, j) => j !== i))}
                className="shrink-0 px-2 text-xs text-slate-500 hover:text-rose-700">Remove</button>
            </div>
            <textarea rows={3} value={c.text} onChange={(e) => change(i, 'text', e.target.value)} aria-label="Clause text"
              className={`${inputClass} mt-2`} />
          </li>
        ))}
      </ul>
      <button onClick={() => setClauses([...clauses, { number: '', title: '', text: '' }])}
        className="mt-2 text-xs font-semibold text-indigo-600 hover:text-indigo-800">+ Add a clause</button>

      {error && <p className="mt-3 text-sm text-rose-600">{error}</p>}
      <div className="mt-4 flex items-center gap-4">
        <button onClick={apply} disabled={busy || clauses.length === 0}
          className="rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white hover:bg-indigo-700 disabled:bg-slate-300">
          {busy ? 'Saving…' : `Use these ${clauses.length} clauses`}
        </button>
        <button onClick={onCancel} className="text-sm text-slate-600 hover:text-slate-900">Not now</button>
      </div>
    </div>
  )
}
