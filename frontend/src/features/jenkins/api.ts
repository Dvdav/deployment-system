import { integrationRequest } from '../../shared/api/integration';
import type { Diagnostics } from '../../shared/ui/CheckIndicator';

export type Connection = {
  id: string;
  name: string;
  url: string;
  description: string | null;
  active: boolean;
  version: string;
  diagnostics: Diagnostics & { errorCode: string | null };
};

export type JobType = 'PIPELINE' | 'MULTIBRANCH';

export type Job = {
  id: string;
  externalId: string;
  type: JobType;
  detectedType: JobType | null;
  active: boolean;
  version: string;
  diagnostics: Connection['diagnostics'];
};

export type JobView = { job: Job; displayName: string };
export type TypeConfirmation = { jobId: string; version: string; previousType: JobType; detectedType: JobType };
export type SyncScope = { branch: string | null; changed: boolean; revision: number | null; errorCode: string | null; message: string };
export type SyncResult = { scopes: SyncScope[] };

export function jenkinsApi<T>(path = '', method = 'GET', body?: unknown, operation?: string) {
  return integrationRequest<T>('/api/jenkins-connections', path, method, body, operation);
}

export const jobTypeLabel: Record<JobType, string> = { PIPELINE: 'Pipeline', MULTIBRANCH: 'Multibranch Pipeline' };

const reasons: Record<string, string> = {
  JENKINS_AUTHENTICATION_FAILED: 'Jenkins could not authenticate the supplied account.',
  JENKINS_AUTH_NOT_PROVEN: 'Jenkins reports a signed-in account without an API token.',
  JENKINS_ACCESS_DENIED: 'The Jenkins account lacks read access.',
  JENKINS_JOB_NOT_FOUND: 'The Jenkins job or branch does not exist or is invisible to this account.',
  JENKINS_UNSUPPORTED_JOB: 'Jenkins returned an unsupported job type.',
  JENKINS_TIMEOUT: 'The Jenkins request timed out.',
  JENKINS_NETWORK_ERROR: 'A network error interrupted the Jenkins request.',
  JENKINS_UNAVAILABLE: 'Jenkins is temporarily unavailable.',
  JENKINS_THROTTLED: 'Jenkins is rate limiting requests.',
  JENKINS_TLS_ERROR: 'Jenkins TLS validation failed.',
  JENKINS_URL_NOT_ALLOWED: 'The Jenkins URL is blocked by the application’s URL policy.',
  CREDENTIALS_UNAVAILABLE: 'The stored Jenkins API token could not be decrypted.',
};

export function diagnosticMessage(value: Connection['diagnostics']): Diagnostics {
  return { ...value, message: value.errorCode ? reasons[value.errorCode] ?? 'Jenkins returned an unexpected API response.' : undefined };
}
