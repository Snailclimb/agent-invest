/** Keep Axios transport details while exposing the server's user-facing message. */
export const enrichHttpError = error => {
  const data = error?.response?.data
  if (data && typeof data.message === 'string' && data.message.trim()) {
    error.message = data.message
  }
  if (data?.code != null) error.businessCode = data.code
  return error
}
