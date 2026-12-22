import {
  LayoutDashboard, Building2, Hotel, CalendarDays, BedDouble, Users,
  Sparkles, ConciergeBell, ReceiptText, ContactRound, Boxes, Wallet,
  BarChart3, Settings,
} from 'lucide-react'

export const navigation = [
  { label: 'Workspace', items: [
    { label: 'Dashboard', path: '/', icon: LayoutDashboard },
    { label: 'Organizations', path: '/organizations', icon: Building2 },
    { label: 'Hotels', path: '/hotels', icon: Hotel },
  ] },
  { label: 'Operations', items: [
    { label: 'Reservations', path: '/reservations', icon: CalendarDays },
    { label: 'Rooms', path: '/rooms', icon: BedDouble },
    { label: 'Guests', path: '/guests', icon: Users },
    { label: 'Housekeeping', path: '/housekeeping', icon: Sparkles },
    { label: 'Hotel Services', path: '/hotel-services', icon: ConciergeBell },
  ] },
  { label: 'Management', items: [
    { label: 'Billing', path: '/billing', icon: ReceiptText },
    { label: 'Employees', path: '/employees', icon: ContactRound },
    { label: 'Inventory', path: '/inventory', icon: Boxes },
    { label: 'Expenses', path: '/expenses', icon: Wallet },
    { label: 'Reports', path: '/reports', icon: BarChart3 },
    { label: 'Settings', path: '/settings', icon: Settings },
  ] },
]
