// Some sites build their videos in the page, so no request for a video file can be blocked.
document.addEventListener('play', (event) => {
  if (event.target instanceof HTMLVideoElement) event.target.pause();
}, true);
