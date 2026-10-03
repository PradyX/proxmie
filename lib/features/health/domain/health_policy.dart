/// Connection-owned, opt-in thresholds. Values are percentages, not rates.
class HealthPolicy {
  const HealthPolicy({
    this.storagePressure = false,
    this.resourcePressure = false,
    this.storagePercent = 90,
    this.cpuPercent = 90,
    this.memoryPercent = 90,
    this.samples = 3,
    this.cooldownMinutes = 15,
    this.stateGuests = const {},
    this.protectedGuests = const {},
    this.backupAgeDays = 1,
  });
  final bool storagePressure, resourcePressure;
  final int storagePercent, cpuPercent, memoryPercent, samples, cooldownMinutes;

  /// Stable kind-ID identities, owned by the enclosing connection.
  final Set<String> stateGuests, protectedGuests;
  final int backupAgeDays;
  HealthPolicy copyWith({
    bool? storagePressure,
    bool? resourcePressure,
    int? storagePercent,
    int? cpuPercent,
    int? memoryPercent,
    int? samples,
    int? cooldownMinutes,
    Set<String>? stateGuests,
    Set<String>? protectedGuests,
    int? backupAgeDays,
  }) => HealthPolicy(
    storagePressure: storagePressure ?? this.storagePressure,
    resourcePressure: resourcePressure ?? this.resourcePressure,
    storagePercent: storagePercent ?? this.storagePercent,
    cpuPercent: cpuPercent ?? this.cpuPercent,
    memoryPercent: memoryPercent ?? this.memoryPercent,
    samples: samples ?? this.samples,
    cooldownMinutes: cooldownMinutes ?? this.cooldownMinutes,
    stateGuests: stateGuests ?? this.stateGuests,
    protectedGuests: protectedGuests ?? this.protectedGuests,
    backupAgeDays: backupAgeDays ?? this.backupAgeDays,
  );
}
