/**
 * 中国市场时间工具
 */

const getChinaMinutes = () => {
  const now = new Date()
  const china = new Date(now.toLocaleString('en-US', { timeZone: 'Asia/Shanghai' }))
  const day = china.getDay()
  const mins = china.getHours() * 60 + china.getMinutes()
  return { day, mins }
}

export const resolveMarketStatus = () => {
  const { day, mins } = getChinaMinutes()
  if (day === 0 || day === 6) return '休市'
  if (mins < 555) return '盘前'
  if (mins < 690) return '交易中'
  if (mins < 780) return '午间休市'
  if (mins < 900) return '交易中'
  return '盘后'
}

export const isDuringTradingHours = () => {
  const { day, mins } = getChinaMinutes()
  if (day === 0 || day === 6) return false
  return (mins >= 555 && mins <= 690) || (mins >= 780 && mins <= 900)
}
