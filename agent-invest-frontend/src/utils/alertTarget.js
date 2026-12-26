const ABSOLUTE_PRICE_CONDITIONS = new Set(['ABOVE', 'BELOW', 'CROSS_UP', 'CROSS_DOWN'])
const PERCENT_CONDITIONS = new Set(['CHANGE_PERCENT_UP', 'CHANGE_PERCENT_DOWN'])

export const toPositivePrice = value => {
  const price = Number(value)
  return Number.isFinite(price) && price > 0 ? Number(price.toFixed(2)) : 0
}

export const shouldAutofillAlertTarget = ({
  editing,
  ruleType,
  conditionType,
  targetValue
}) => (
  !editing
  && ruleType === 'PRICE'
  && ABSOLUTE_PRICE_CONDITIONS.has(conditionType)
  && !toPositivePrice(targetValue)
)

export const isAutoFilledAlertTarget = (targetValue, autoFilledTargetValue) => {
  const autoFilledPrice = toPositivePrice(autoFilledTargetValue)
  return Boolean(autoFilledPrice && toPositivePrice(targetValue) === autoFilledPrice)
}

const resolveTargetKind = (ruleType, conditionType) => {
  if (ruleType === 'TECHNICAL') return 'TECHNICAL'
  if (ABSOLUTE_PRICE_CONDITIONS.has(conditionType)) return 'ABSOLUTE_PRICE'
  if (PERCENT_CONDITIONS.has(conditionType)) return 'PERCENT'
  if (conditionType === 'VOLUME_SURGE') return 'VOLUME'
  return 'OTHER'
}

export const shouldResetAlertTarget = (ruleType, previousConditionType, nextConditionType) => (
  resolveTargetKind(ruleType, previousConditionType) !== resolveTargetKind(ruleType, nextConditionType)
)
