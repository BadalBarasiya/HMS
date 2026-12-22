import { useEffect } from 'react'
import { Navigate, Outlet, useLocation } from 'react-router-dom'
import { useDispatch, useSelector } from 'react-redux'
import { selectIsAuthenticated, sessionEnded } from '../store/authSlice'

// Wraps routes that need a signed-in user. This only controls what the UI shows:
// the backend still checks the token on every API request.
export default function ProtectedRoute() {
  const authenticated = useSelector(selectIsAuthenticated)
  const expiresAt = useSelector(state => state.auth.expiresAt)
  const dispatch = useDispatch()
  const location = useLocation()

  // End the session when the 15-minute token runs out, without waiting for a 401.
  useEffect(() => {
    if (!authenticated || !expiresAt) return undefined
    const timer = setTimeout(() => dispatch(sessionEnded()), Math.max(expiresAt - Date.now(), 0))
    return () => clearTimeout(timer)
  }, [authenticated, expiresAt, dispatch])

  if (!authenticated) return <Navigate to="/login" replace state={{ from: location }} />
  return <Outlet />
}
