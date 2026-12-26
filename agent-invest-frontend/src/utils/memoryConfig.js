export const normalizeMemoryConfig = config => ({
  enabled: config?.enabled ?? true,
  recentRoundsKeep: config?.recentRoundsKeep ?? 4,
  maxKeyFacts: config?.maxKeyFacts ?? 20,
  summaryMaxLength: config?.summaryMaxLength ?? 300,
  summaryModel: config?.summaryModel ?? '',
  compressionThreshold: config?.compressionThreshold ?? 5
})
