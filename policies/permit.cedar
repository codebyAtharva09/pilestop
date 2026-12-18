// P-PERMIT: the only way to get ALLOW.
permit (principal, action == Kohra::Action::"SendAlert", resource)
when {
  (context.level == "CONFIRMED" && context.timeToHazardS <= 150) ||
  (context.level == "POSSIBLE" && context.timeToHazardS <= 60)
};
