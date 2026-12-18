// All coordinates are offsets from a local anchor. Times are seconds.
// Top-level declarations rerun on reload. No persistent JS event handlers.
(function () {
  const radius = 32
  // Keep the same value across the two tested Rhino runtimes.
  const pi = 3.141592653589793
  const keys = []
  for (let i = 0; i <= 8; i++) {
    let a = pi * i / 16
    keys.push({
      t: i * 1.5,
      position: [Math.cos(a) * radius, 4 + i, Math.sin(a) * radius],
      target: [0, 2, 0],
      fov: 62 - i * 2
    })
  }
  Director.submit(JSON.stringify({ id: 'orbit', keys: keys }))
})()
