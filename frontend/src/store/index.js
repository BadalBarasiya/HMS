import { configureStore, createSlice } from '@reduxjs/toolkit'

const dashboard = createSlice({
  name: 'dashboard',
  initialState: { showPreview: true },
  reducers: {
    setShowPreview(state, action) { state.showPreview = action.payload },
  },
})

export const { setShowPreview } = dashboard.actions
export const store = configureStore({ reducer: { dashboard: dashboard.reducer } })
