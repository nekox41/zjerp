// One generation owns both the analysis and every output request for that analysis.
export function splitJob() {
  let generation = 0
  const invalidate = () => ++generation
  function snapshot(result, kind) {
    const ticket = generation
    return {
      current: () => ticket === generation,
      path: result && '/tools/pdf-color-split/' + encodeURIComponent(result.jobId) + '/' + kind,
      name: kind === 'bw' ? result?.bwFileName : result?.colorFileName
    }
  }
  return { invalidate, snapshot }
}
