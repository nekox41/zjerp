const landline = '0371-53392119'
export function stripPrefix(value) {
  return String(value || '').trim().replace(/^0371-53392119\s*[/／]\s*/, '')
}
export function printedPhone(value) {
  const phone = stripPrefix(value)
  return phone === landline ? phone : landline + '/' + phone
}
export function validPhone(value) {
  const phone = stripPrefix(value)
  return phone.length <= 200 && phone.replace(/\D/g, '').length >= 5 &&
    /^\+?[0-9]{2,15}(?:-[0-9]{1,12})*(?:(?:转|#|ext\.?|x)[0-9]{1,8})?$/i.test(phone.replace(/[ ()（）]/g, ''))
}
export function currentCard(cards, project) {
  return cards?.find(c => c.starts_on === project?.planned_start && c.ends_on === project?.planned_end)
}
