import { Route, Routes } from 'react-router-dom'
import DashboardLayout from './components/DashboardLayout'
import ProtectedRoute from './components/ProtectedRoute'
import DashboardPage from './pages/DashboardPage'
import OrganizationsPage from './pages/OrganizationsPage'
import ComingSoonPage from './pages/ComingSoonPage'
import LoginPage from './pages/LoginPage'
import RegisterPage from './pages/RegisterPage'
import VerifyEmailPage from './pages/VerifyEmailPage'
import { navigation } from './data/navigation'
import './App.css'

export default function App() {
  const placeholders = navigation.flatMap(group => group.items)
    .filter(item => !['/', '/organizations', '/hotels'].includes(item.path))
  return <Routes>
    <Route path="login" element={<LoginPage />} />
    <Route path="register" element={<RegisterPage />} />
    <Route path="verify-email" element={<VerifyEmailPage />} />
    <Route element={<ProtectedRoute />}>
      <Route element={<DashboardLayout />}>
        <Route index element={<DashboardPage />} />
        <Route path="organizations" element={<OrganizationsPage />} />
        <Route path="hotels" element={<OrganizationsPage hotelFocus />} />
        {placeholders.map(item => <Route key={item.path} path={item.path} element={<ComingSoonPage />} />)}
        <Route path="*" element={<ComingSoonPage />} />
      </Route>
    </Route>
  </Routes>
}
