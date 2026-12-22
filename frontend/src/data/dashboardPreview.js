// Illustrative UI data only. No values in this file come from the API.
export const preview = {
  stats: { hotels: '08', rooms: '248', checkIns: '18', checkOuts: '12', occupancy: '78%' },
  roomStatus: [
    { label: 'Occupied', count: 193, color: '#4263eb' },
    { label: 'Available', count: 34, color: '#20a486' },
    { label: 'Housekeeping', count: 15, color: '#f1ac46' },
    { label: 'Maintenance', count: 6, color: '#a08ce4' },
  ],
  reservations: [
    { id: 'RS-1048', guest: 'Olivia Bennett', hotel: 'Harbor View', room: '204', arrival: 'Today', status: 'Checked in' },
    { id: 'RS-1047', guest: 'Daniel Morgan', hotel: 'Grand Central', room: '318', arrival: 'Today', status: 'Confirmed' },
    { id: 'RS-1046', guest: 'Amelia Brooks', hotel: 'Harbor View', room: '112', arrival: 'Tomorrow', status: 'Confirmed' },
    { id: 'RS-1045', guest: 'Noah Williams', hotel: 'City Suites', room: '406', arrival: 'Today', status: 'Pending' },
  ],
  activities: [
    { title: 'Guest checked in', detail: 'Olivia Bennett · Harbor View', time: '12 min ago', type: 'checkin' },
    { title: 'Room ready', detail: 'Room 215 · Grand Central', time: '28 min ago', type: 'room' },
    { title: 'Reservation confirmed', detail: 'Daniel Morgan · Grand Central', time: '45 min ago', type: 'reservation' },
  ],
}
