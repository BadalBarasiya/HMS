import { useDispatch, useSelector } from 'react-redux'
import { Building2, BedDouble, LogIn, LogOut, PieChart, CalendarDays, ArrowDownRight, KeyRound, CalendarCheck, Sparkles } from 'lucide-react'
import PageHeader from '../components/PageHeader'
import StatCard from '../components/StatCard'
import DataTable from '../components/DataTable'
import StatusBadge from '../components/StatusBadge'
import { preview } from '../data/dashboardPreview'
import { setShowPreview } from '../store'

const cards = [
  { key: 'hotels', label: 'Total Hotels', icon: Building2, tone: 'indigo' },
  { key: 'rooms', label: 'Total Rooms', icon: BedDouble, tone: 'sky' },
  { key: 'checkIns', label: "Today's Check-ins", icon: LogIn, tone: 'green' },
  { key: 'checkOuts', label: "Today's Check-outs", icon: LogOut, tone: 'orange' },
  { key: 'occupancy', label: 'Occupancy Rate', icon: PieChart, tone: 'purple' },
]
const columns = [
  { key: 'guest', label: 'Guest', render: row => <div className="guest-cell"><span className="guest-avatar">{row.guest.split(' ').map(part => part[0]).join('')}</span><span><strong>{row.guest}</strong><small>{row.id}</small></span></div> },
  { key: 'hotel', label: 'Hotel' },
  { key: 'arrival', label: 'Arrival' },
  { key: 'status', label: 'Status', render: row => <StatusBadge status={row.status} /> },
]
const activityIcons = { checkin: KeyRound, room: Sparkles, reservation: CalendarCheck }

function RoomStatus({ visible }) {
  const total = preview.roomStatus.reduce((sum, item) => sum + item.count, 0)
  const { segments } = preview.roomStatus.reduce((result, item) => {
    const end = result.position + item.count / total * 100
    return {
      position: end,
      segments: [...result.segments, item.color + ' ' + result.position + '% ' + end + '%'],
    }
  }, { position: 0, segments: [] })
  const stops = segments.join(', ')
  return <section className="panel room-panel">
    <div className="panel-heading"><div><h2>Room status</h2><p>Current room distribution</p></div></div>
    {visible ? <>
      <div className="donut" style={{ background: 'conic-gradient(' + stops + ')' }}>
        <div className="donut-center"><strong>{total}</strong><span>Total rooms</span></div>
      </div>
      <div className="room-legend">{preview.roomStatus.map(item => <div key={item.label}>
        <span><i style={{ background: item.color }} />{item.label}</span><strong>{item.count}</strong>
      </div>)}</div>
    </> : <p className="panel-empty">Room data is not connected.</p>}
  </section>
}

export default function DashboardPage() {
  const visible = useSelector(state => state.dashboard.showPreview)
  const dispatch = useDispatch()
  const date = new Intl.DateTimeFormat('en', { weekday: 'short', month: 'short', day: 'numeric', year: 'numeric' }).format(new Date())
  return <div className="dashboard-page">
    <PageHeader title="Dashboard overview" description="A snapshot of your hotel operations and daily performance.">
      <div className="date-pill"><CalendarDays size={17} />{date}</div>
    </PageHeader>
    <div className="section-heading"><div><h2>Performance overview</h2><p>Key metrics across your workspace</p></div>
      <button className="preview-toggle" onClick={() => dispatch(setShowPreview(!visible))} aria-pressed={visible}>
        <span className={'toggle-track ' + (visible ? 'on' : '')}><i /></span>{visible ? 'Sample data on' : 'Sample data off'}
      </button>
    </div>
    <div className="stats-grid">{cards.map(({ key, ...card }) => <StatCard key={key} {...card} value={visible ? preview.stats[key] : null} />)}</div>
    <div className="dashboard-grid">
      <section className="panel reservations-panel">
        <div className="panel-heading"><div><h2>Recent reservations</h2><p>Latest reservation activity</p></div><span className="panel-icon"><CalendarCheck size={19} /></span></div>
        <DataTable columns={columns} rows={visible ? preview.reservations : []} rowKey="id" emptyText="Reservation data is not connected." />
        <div className="panel-foot">{visible ? 'Showing ' + preview.reservations.length + ' sample reservations' : 'No API data connected'}</div>
      </section>
      <RoomStatus visible={visible} />
    </div>
    <section className="panel activity-panel">
      <div className="panel-heading"><div><h2>Recent activities</h2><p>Latest updates across properties</p></div><span className="panel-icon"><ArrowDownRight size={19} /></span></div>
      {visible ? <div className="activity-list">{preview.activities.map(activity => {
        const Icon = activityIcons[activity.type]
        return <div className="activity-item" key={activity.title}>
          <span className={'activity-icon ' + activity.type}><Icon size={18} /></span>
          <div><strong>{activity.title}</strong><p>{activity.detail}</p></div>
          <time>{activity.time}</time>
        </div>
      })}</div> : <p className="panel-empty">Activity data is not connected.</p>}
    </section>
    <p className="preview-note">{visible ? 'Dashboard values are illustrative sample data. Organization and hotel workspaces use the API.' : 'Dashboard data is not connected to the API yet.'}</p>
  </div>
}
