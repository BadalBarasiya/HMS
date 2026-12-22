import axios from 'axios'

export async function request(path, options = {}) {
  const response = await axios({
    url: path,
    method: options.method || 'GET',
    headers: options.headers,
    data: options.body,
  })
  return response.data
}
