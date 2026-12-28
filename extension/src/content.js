// Hides images and videos on the pages the rules name. Blocking the files is not enough: some
// sites draw them from data already in the page, or build their videos there.
(() => {
  const styles = {
    images: 'img,picture,svg image,input[type="image"]{display:none!important}*{background-image:none!important}',
    videos: 'video{display:none!important}'
  };
  let hideVideos = false;

  const style = document.createElement('style');
  function show(result) {
    hideVideos = result.videos;
    style.textContent = (result.images ? styles.images : '') + (result.videos ? styles.videos : '');
    if (style.textContent && !style.isConnected) (document.head || document.documentElement).append(style);
    if (hideVideos) document.querySelectorAll('video').forEach((video) => video.pause());
  }

  document.addEventListener('play', (event) => {
    if (hideVideos && event.target instanceof HTMLVideoElement) event.target.pause();
  }, true);

  async function ask() {
    try {
      const result = await chrome.runtime.sendMessage({ type: 'treatment', url: location.href });
      if (result) show(result);
    } catch (e) { /* The extension was updated under this page. */ }
  }

  ask();
  // The rules, or the address of a page that changes without loading, may have changed.
  chrome.runtime.onMessage.addListener((message) => { if (message.type === 'changed') ask(); });
})();
