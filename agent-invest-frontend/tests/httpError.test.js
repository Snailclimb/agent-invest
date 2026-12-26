import assert from 'node:assert/strict'
import test from 'node:test'
import { enrichHttpError } from '../src/utils/httpError.js'

test('uses the server message without losing Axios transport details', () => {
  const error = Object.assign(new Error('Request failed with status code 400'), {
    code: 'ERR_BAD_REQUEST',
    response: { status: 400, data: { code: 400, message: '股票代码格式无效' } }
  })
  assert.equal(enrichHttpError(error), error)
  assert.equal(error.message, '股票代码格式无效')
  assert.equal(error.code, 'ERR_BAD_REQUEST')
  assert.equal(error.businessCode, 400)
  assert.equal(error.response.status, 400)
})

test('keeps useful transport errors for network failures and malformed responses', () => {
  for (const data of [undefined, '<html>Bad gateway</html>', { message: '' }, { message: {} }]) {
    const error = new Error('Network Error')
    error.response = { data }
    assert.equal(enrichHttpError(error).message, 'Network Error')
  }
  const timeout = new Error('timeout exceeded')
  assert.equal(enrichHttpError(timeout), timeout)
})
