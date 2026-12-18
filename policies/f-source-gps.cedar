// F-SOURCE-GPS: the stopped phone's GPS was poor or old.
forbid (principal, action, resource) when { context.sourceAccuracyM > 30 || context.sourceFixAgeS > 10 };
