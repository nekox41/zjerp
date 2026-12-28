export const technicalServiceLabels = { fire_inspection:'消防检测', fire_assessment:'消防评定', fire_evaluation:'消防评估', other:'其他服务' }
export function projectServices(project) {
  if (Array.isArray(project?.serviceNumbers) && project.serviceNumbers.length) return project.serviceNumbers
  if (project?.service_number_json) {
    try { const rows=JSON.parse(project.service_number_json); if(Array.isArray(rows)&&rows.length)return rows } catch { /* historical response */ }
  }
  return project?.service_type ? [{service_type:project.service_type,project_no:project.project_no}] : []
}
export const serviceNamesOf = p => projectServices(p).map(s=>technicalServiceLabels[s.service_type]||s.service_type).join('、')
