import { createAsyncThunk, createSlice } from '@reduxjs/toolkit'
import { loadSession } from '../auth/session'
import { getCurrentUserRequest } from '../auth/authApi'

// Holds only the access token and when it stops being valid. The token is an opaque
// credential here: it is never decoded, and the backend decides what it may access.
const saved = loadSession()

const USER_LOAD_FAILED = 'Could not load your account details. Please try again.'

// Loads the signed-in user's own profile from GET /api/auth/me. It takes no user id or email: the backend
// identifies the user from the token. Call fetchCurrentUser() normally, or fetchCurrentUser({ force: true })
// to refresh a profile that is already loaded (for example after email verification).
// A 401 is handled by the Axios interceptor (it ends the session), so it is not handled again here.
export const fetchCurrentUser = createAsyncThunk(
  'auth/fetchCurrentUser',
  async (_options, { rejectWithValue }) => {
    try {
      const data = await getCurrentUserRequest()
      if (!data || typeof data.id !== 'string' || typeof data.email !== 'string') {
        return rejectWithValue('Unexpected response from the server.')
      }
      // Keep only the four account fields, whatever else the response might contain.
      return {
        id: data.id,
        name: typeof data.name === 'string' ? data.name : '',
        email: data.email,
        emailVerified: data.emailVerified === true,
      }
    } catch (error) {
      // ApiError messages are already safe to show: they never contain tokens or request details.
      return rejectWithValue(typeof error?.message === 'string' && error.message ? error.message : USER_LOAD_FAILED)
    }
  },
  {
    condition: (options, { getState }) => {
      const { token, userStatus } = getState().auth
      if (!token) return false // nobody is signed in
      if (userStatus === 'loading') return false // a request is already running
      if (userStatus === 'loaded' && !options?.force) return false // already have it
      return true
    },
  },
)

const authSlice = createSlice({
  name: 'auth',
  initialState: {
    token: saved ? saved.token : null,
    expiresAt: saved ? saved.expiresAt : null,
    notice: '',
    user: null, // { id, name, email, emailVerified } of the signed-in user, kept in memory only
    userStatus: 'idle', // 'idle' | 'loading' | 'loaded' | 'failed'
    userError: null,
    // Id of the request whose answer may still be stored. A late answer from a session that has since
    // ended (or from a different user who signed in afterwards) no longer matches and is ignored.
    userRequestId: null,
  },
  reducers: {
    signedIn: {
      reducer(state, action) {
        state.token = action.payload.token
        state.expiresAt = action.payload.expiresAt
        state.notice = ''
        clearUser(state) // never show a previous user's details after a new sign-in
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
      clearUser(state)
    },
    sessionEnded(state) {
      state.token = null
      state.expiresAt = null
      state.notice = 'Your session has expired. Please sign in again.'
      clearUser(state)
    },
    noticeCleared(state) {
      state.notice = ''
    },
  },
  extraReducers: builder => {
    builder
      .addCase(fetchCurrentUser.pending, (state, action) => {
        // Keep any user already loaded while a refresh runs, so nothing flickers.
        state.userStatus = 'loading'
        state.userError = null
        state.userRequestId = action.meta.requestId
      })
      .addCase(fetchCurrentUser.fulfilled, (state, action) => {
        if (state.userRequestId !== action.meta.requestId) return
        state.user = action.payload
        state.userStatus = 'loaded'
        state.userError = null
        state.userRequestId = null
      })
      .addCase(fetchCurrentUser.rejected, (state, action) => {
        if (state.userRequestId !== action.meta.requestId) return
        state.userStatus = 'failed'
        state.userError = action.payload || USER_LOAD_FAILED
        state.userRequestId = null
      })
  },
})

function clearUser(state) {
  state.user = null
  state.userStatus = 'idle'
  state.userError = null
  state.userRequestId = null
}

export const { signedIn, signedOut, sessionEnded, noticeCleared } = authSlice.actions
export const selectIsAuthenticated = state => Boolean(state.auth.token)
export const selectCurrentUser = state => state.auth.user
export const selectUserStatus = state => state.auth.userStatus
export const selectUserError = state => state.auth.userError
export default authSlice.reducer
