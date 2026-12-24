import { createAsyncThunk, createSlice } from '@reduxjs/toolkit'
import { request } from '../api'
import { readSavedOrganization } from '../organization/selectionStorage'
import { sessionEnded, signedIn, signedOut } from './authSlice'

// The signed-in user's organizations and which one is selected. Everything comes from GET /api/organizations,
// which returns only the organizations the signed-in user belongs to, so nothing here can reveal another
// user's organizations. The selection is always one of those organizations: a saved id from the browser is a
// hint that is checked against that list (chooseOrganization) and ignored when it is not in it.

const LOAD_FAILED = 'Could not load your organizations. Please try again.'

// Which organization to select. Rules, in order:
//  - no organizations: nothing is selected;
//  - exactly one: select it;
//  - several: the preferred one (the current selection, or the one remembered from last time) if it is in the
//    list, otherwise the first organization of the list.
export function chooseOrganization(items, preferredId) {
  if (!Array.isArray(items) || items.length === 0) return null
  if (items.length === 1) return items[0].id
  return items.some(item => item.id === preferredId) ? preferredId : items[0].id
}

function cleanList(data) {
  return Array.isArray(data)
    ? data.filter(item => item && typeof item.id === 'string' && item.id && typeof item.name === 'string')
    : []
}

// Loads the organizations of the signed-in user. `userId` comes from the loaded profile (GET /api/auth/me) and
// only selects which remembered choice to read: the request itself carries no user id.
// Pass force: true to load again (for example a manual retry); the current selection is kept if still valid.
export const loadOrganizations = createAsyncThunk(
  'organizations/load',
  async ({ userId }, { rejectWithValue }) => {
    try {
      const items = cleanList(await request('/api/organizations'))
      return { items, savedId: readSavedOrganization(userId) }
    } catch (error) {
      return rejectWithValue(typeof error?.message === 'string' && error.message ? error.message : LOAD_FAILED)
    }
  },
  {
    condition: ({ userId, force } = {}, { getState }) => {
      if (typeof userId !== 'string' || !userId) return false
      const { organizations } = getState()
      if (organizations.status === 'loading') return false // one request at a time
      // Already loaded (or failed) for this very user: do nothing unless explicitly asked to.
      return force === true || organizations.userId !== userId || organizations.status === 'idle'
    },
  },
)

const initialState = {
  userId: null, // whose organizations these are
  items: [], // [{ id, name, createdAt, updatedAt }]
  selectedId: null,
  status: 'idle', // 'idle' | 'loading' | 'loaded' | 'failed'
  error: '',
  requestId: null, // only the answer to this request may be stored
}

const organizationSlice = createSlice({
  name: 'organizations',
  initialState,
  reducers: {
    // Selects an organization, but only one that is in the loaded list. Anything else (an id from storage, from
    // the URL, from another user) is ignored.
    organizationSelected(state, action) {
      if (state.items.some(item => item.id === action.payload)) state.selectedId = action.payload
    },
    // A newly created organization joins the list and becomes the selected one.
    organizationAdded(state, action) {
      const created = cleanList([action.payload])[0]
      if (!created || state.items.some(item => item.id === created.id)) return
      state.items.push(created)
      state.selectedId = created.id
    },
    organizationRenamed(state, action) {
      const updated = cleanList([action.payload])[0]
      if (updated) state.items = state.items.map(item => item.id === updated.id ? updated : item)
    },
  },
  extraReducers: builder => {
    builder
      .addCase(loadOrganizations.pending, (state, action) => {
        const sameUser = state.userId === action.meta.arg.userId
        if (!sameUser) Object.assign(state, initialState) // never show another user's organizations while loading
        state.userId = action.meta.arg.userId
        state.status = 'loading'
        state.error = ''
        state.requestId = action.meta.requestId
      })
      .addCase(loadOrganizations.fulfilled, (state, action) => {
        if (state.requestId !== action.meta.requestId) return // a late answer for a session that has ended
        const { items, savedId } = action.payload
        state.items = items
        state.selectedId = chooseOrganization(items, items.some(item => item.id === state.selectedId) ? state.selectedId : savedId)
        state.status = 'loaded'
        state.error = ''
        state.requestId = null
      })
      .addCase(loadOrganizations.rejected, (state, action) => {
        if (state.requestId !== action.meta.requestId) return
        state.status = 'failed'
        state.error = action.payload || LOAD_FAILED
        state.requestId = null
      })
      // Signing in, out or losing the session invalidates everything: the next user starts from nothing.
      .addCase(signedIn, () => initialState)
      .addCase(signedOut, () => initialState)
      .addCase(sessionEnded, () => initialState)
  },
})

export const { organizationSelected, organizationAdded, organizationRenamed } = organizationSlice.actions
export const selectOrganizations = state => state.organizations.items
export const selectSelectedOrganizationId = state => state.organizations.selectedId
export const selectOrganizationStatus = state => state.organizations.status
export const selectOrganizationError = state => state.organizations.error
export default organizationSlice.reducer
