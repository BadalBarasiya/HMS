export function validateInvite(email, role, roles) {
  const errors = {}
  const address = typeof email === 'string' ? email.trim() : ''
  if (!address) errors.email = 'Email is required.'
  else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(address)) errors.email = 'Enter a valid email address.'
  if (!role || !Array.isArray(roles) || !roles.includes(role)) errors.role = 'Select a role.'
  return errors
}
