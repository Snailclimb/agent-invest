import axios from 'axios'
import { clearSWRCache } from '@/utils/passiveSWR'
import { enrichHttpError } from '@/utils/httpError'

const api = axios.create({
  baseURL: '/api',
  timeout: 30000
})

// 请求拦截器
api.interceptors.request.use(
  config => {
    const token = localStorage.getItem('token')
    if (token) {
      config.headers.Authorization = token
    }
    return config
  },
  error => Promise.reject(error)
)

// 响应拦截器
api.interceptors.response.use(
  response => {
    response.config?.onResponseDuration?.(response.duration)
    if (response.data.code === 200) {
      return response.data
    } else {
      const error = new Error(response.data.message || '请求失败')
      error.code = response.data.code
      return Promise.reject(error)
    }
  },
  error => {
    if (error.response) error.config?.onResponseDuration?.(error.response.duration)
    if (error.response?.status === 401) {
      clearSWRCache()
      localStorage.removeItem('token')
      window.location.href = '/login'
    }
    return Promise.reject(enrichHttpError(error))
  }
)

export default api
