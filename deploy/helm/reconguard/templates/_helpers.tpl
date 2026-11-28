{{- define "reconguard.fullname" -}}
{{- printf "%s-%s" .root.Release.Name .key | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{- define "reconguard.labels" -}}
app.kubernetes.io/name: {{ .svc.appName }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/part-of: reconguard
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
helm.sh/chart: {{ printf "%s-%s" .root.Chart.Name .root.Chart.Version }}
{{- end -}}

{{- define "reconguard.selector" -}}
app.kubernetes.io/name: {{ .svc.appName }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{- define "reconguard.secretName" -}}
{{- if .root.Values.secrets.create -}}{{ printf "%s-secrets" .root.Release.Name }}{{- else -}}{{ .name }}{{- end -}}
{{- end -}}
