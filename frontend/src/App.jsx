import { Route, Routes } from 'react-router-dom'
import DashboardLayout from './components/DashboardLayout'
import DashboardPage from './pages/DashboardPage'
import OrganizationsPage from './pages/OrganizationsPage'
import ComingSoonPage from './pages/ComingSoonPage'
import { navigation } from './data/navigation'
import './App.css'

export default function App() {
  const placeholders = navigation.flatMap(group => group.items)
    .filter(item => !['/', '/organizations', '/hotels'].includes(item.path))
  return <Routes>
    <Route element={<DashboardLayout />}>
      <Route index element={<DashboardPage />} />
      <Route path="organizations" element={<OrganizationsPage />} />
      <Route path="hotels" element={<OrganizationsPage hotelFocus />} />
      {placeholders.map(item => <Route key={item.path} path={item.path} element={<ComingSoonPage />} />)}
      <Route path="*" element={<ComingSoonPage />} />
    </Route>
  </Routes>
}
