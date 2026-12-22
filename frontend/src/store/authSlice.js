import { createSlice } from '@reduxjs/toolkit'
import { loadSession } from '../auth/session'

// Holds only the access token and when it stops being valid. The token is an opaque
// credential here: it is never decoded, and the backend decides what it may access.
const saved = loadSession()

const authSlice = createSlice({
  name: 'auth',
  initialState: {
    token: saved ? saved.token : null,
    expiresAt: saved ? saved.expiresAt : null,
    notice: '',
  },
  reducers: {
    signedIn: {
      reducer(state, action) {
        state.token = action.payload.token
        state.expiresAt = action.payload.expiresAt
        state.notice = ''
      },
      // Time is read here, outside the reducer, so the reducer stays pure.
      prepare({ accessToken, expiresIn }) {
        const seconds = Number.isFinite(expiresIn) && expiresIn > 0 ? expiresIn : 900
        return { payload: { token: accessToken, expiresAt: Date.now() + seconds * 1000 } }
      },
    },
    signedOut(state) {
      state.token = null
      state.expiresAt = null
      state.notice = ''
    },
    sessionEnded(state) {
      state.token = null
      state.expiresAt = null
      state.notice = 'Your session has expired. Please sign in again.'
    },
    noticeCleared(state) {
      state.notice = ''
    },
  },
})

export const { signedIn, signedOut, sessionEnded, noticeCleared } = authSlice.actions
export const selectIsAuthenticated = state => Boolean(state.auth.token)
export default authSlice.reducer
