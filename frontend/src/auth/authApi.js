import api from '../api'

// skipAuth: these public endpoints never receive a token, and a 401 from them
// (wrong credentials) must not be treated as an expired session.

export async function loginRequest({ email, password }) {
  const response = await api.post('/api/auth/login', { email, password }, { skipAuth: true })
  return response.data // { accessToken, tokenType, expiresIn }
}

export async function registerRequest({ name, email, password }) {
  const response = await api.post('/api/auth/register', { name, email, password }, { skipAuth: true })
  return response.data // { id, name, email } (no token)
}
