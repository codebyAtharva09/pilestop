// Kohra Alert policy gate (Cedar, evaluated by Amazon Verified Permissions).
//
// Default deny: anything not permitted here is forbidden. If the policy service
// cannot be reached the Lambda sends nothing and raises a CloudWatch alarm
// (fail closed, and visible).
//
// "sameCarriageway" covers both "same road" and "same direction": every
// carriageway is its own road id, in the direction of travel.

// One alert to one vehicle: only in fog (or Fog Drive), only vehicles behind the
// stop on the same carriageway, and only once per vehicle per incident.
permit (
  principal == Kohra::Service::"alert-service",
  action == Kohra::Action::"SendAlert",
  resource
) when {
  (context.fogArmed || context.fogDriveOn) &&
  context.sameCarriageway &&
  context.upstream &&
  !context.alreadyAlerted
};

// Defence in depth: a second alert to the same device for the same incident is
// always forbidden, whatever else is true.
forbid (
  principal,
  action == Kohra::Action::"SendAlert",
  resource
) when {
  context.alreadyAlerted
};

// Highway patrol is told only about CONFIRMED incidents.
permit (
  principal == Kohra::Service::"alert-service",
  action == Kohra::Action::"SendPatrolMessage",
  resource
) when {
  context.incidentLevel == "CONFIRMED"
};
