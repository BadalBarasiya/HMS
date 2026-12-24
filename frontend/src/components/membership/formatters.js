export function formatRole(role) {
  return typeof role === 'string' && role.trim() ? role.trim().toLowerCase().replace(/^organization_/, '').replaceAll('_', ' ')
    .replace(/\b\w/g, letter => letter.toUpperCase()) : '—'
}

export function formatStatus(status) {
  if (typeof status !== 'string' || !status.trim()) return 'Unknown'
  const text = status.trim().toLowerCase().replaceAll('_', ' ')
  return text.charAt(0).toUpperCase() + text.slice(1)
}

export function formatDate(value) {
  if ((typeof value !== 'string' && typeof value !== 'number') || value === '') return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '—' : new Intl.DateTimeFormat(undefined, {
    dateStyle: 'medium', timeStyle: 'short',
  }).format(date)
}
