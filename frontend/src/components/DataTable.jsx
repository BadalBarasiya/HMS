export default function DataTable({ columns, rows, rowKey, emptyText = 'No data to display.' }) {
  return <div className="table-scroll"><table className="data-table">
    <thead><tr>{columns.map(column => <th key={column.key} scope="col">{column.label}</th>)}</tr></thead>
    <tbody>{rows.length ? rows.map(row => <tr key={row[rowKey]}>
      {columns.map(column => <td key={column.key}>{column.render ? column.render(row) : row[column.key]}</td>)}
    </tr>) : <tr><td colSpan={columns.length} className="empty-cell">{emptyText}</td></tr>}</tbody>
  </table></div>
}
