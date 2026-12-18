// F-RECIPIENT-GPS: the recipient's GPS is poor or old.
forbid (principal, action, resource) when { context.recipientAccuracyM > 30 || context.recipientFixAgeS > 10 };
