import { useLocation } from 'react-router-dom'
import { navigation } from '../data/navigation'
import PageHeader from '../components/PageHeader'

export default function ComingSoonPage() {
  const { pathname } = useLocation()
  const item = navigation.flatMap(group => group.items).find(entry => entry.path === pathname)
  const Icon = item?.icon
  return <>
    <PageHeader title={item?.label || 'Page not found'} description={item ? 'Your workspace navigation.' : 'This page could not be found.'} />
    <div className="panel coming-soon">{Icon && <span className="stat-icon indigo"><Icon size={22} /></span>}
      <h2>{item ? 'Coming soon' : 'Page not found'}</h2>
      <p>{item ? 'This workspace will be available in a future update.' : 'Use the sidebar to return to the dashboard.'}</p>
    </div>
  </>
}
