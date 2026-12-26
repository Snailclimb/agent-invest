export const hasUnknownUsage = (row) =>
  row?.usageMethod === 'UNKNOWN_INCOMPLETE' || Number(row?.unknownUsageCallCount || 0) > 0

export const totalUsageCost = (rows) => {
  if (rows.some(row => row.costEstimate == null || Number(row.unknownCostCallCount || 0) > 0)) return null
  const costs = rows.map(row => Number(row.costEstimate))
  return costs.every(Number.isFinite) ? costs.reduce((sum, value) => sum + value, 0) : null
}
