import { configureStore, createSlice } from '@reduxjs/toolkit'
import authReducer, { sessionEnded } from './authSlice'
import organizationReducer from './organizationSlice'
import { watchSelection } from './organizationPersistence'
import { saveSession, clearSession } from '../auth/session'
import { setUnauthorizedHandler } from '../api'

const dashboard = createSlice({
  name: 'dashboard',
  initialState: { showPreview: true },
  reducers: {
    setShowPreview(state, action) { state.showPreview = action.payload },
  },
})

export const { setShowPreview } = dashboard.actions
export const store = configureStore({
  reducer: { dashboard: dashboard.reducer, auth: authReducer, organizations: organizationReducer },
})

// Remember each user's last selected organization (see organizationPersistence.js).
watchSelection(store)

// Keep sessionStorage in step with the auth state (only when the token changes).
let persistedToken = store.getState().auth.token
store.subscribe(() => {
  const { token, expiresAt } = store.getState().auth
  if (token === persistedToken) return
  persistedToken = token
  if (token) saveSession({ token, expiresAt })
  else clearSession()
})

// A 401 on an authenticated request ends the session; ProtectedRoute then redirects to login.
setUnauthorizedHandler(() => {
  if (store.getState().auth.token) store.dispatch(sessionEnded())
})
