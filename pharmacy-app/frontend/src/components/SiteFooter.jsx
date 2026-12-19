export default function SiteFooter({ compact = false }) {
  if (compact) {
    return (
      <footer className="app-footer-mini">
        <img src="/zavetra-logo.png" alt="Zavetra" />
        <span>&copy; {new Date().getFullYear()} Zavetra. All rights reserved.</span>
        <span className="sep">|</span>
        <span className="hide-sm">SBR Keerthi, Old Madras road, Bengaluru</span>
        <span className="sep hide-sm">|</span>
        <a href="tel:9742446492">9742446492</a>, <a href="tel:8095042235">8095042235</a>
        <span className="sep">|</span>
        <a href="mailto:zavetratech@gmail.com">zavetratech@gmail.com</a>
      </footer>
    );
  }
  return (
    <footer className="site-footer">
      <div className="site-footer-content">
        <div className="site-footer-main">
          <div className="site-footer-brand">
            <img src="/zavetra-logo.png" alt="Zavetra Pharmacy Software" />
            <p>&copy; {new Date().getFullYear()} Zavetra. All rights reserved.</p>
          </div>
          <address className="site-footer-contact" aria-label="Zavetra contact details">
            <div className="site-footer-contact-item">
              <svg className="site-contact-icon" viewBox="0 0 24 24" aria-hidden="true">
                <path d="M20 10c0 5-8 12-8 12S4 15 4 10a8 8 0 1 1 16 0Z" />
                <circle cx="12" cy="10" r="2.5" />
              </svg>
              <span>
                <strong>Zavetra Tech Address</strong>
                <span>SBR Keerthi, Old Madras road, Bengaluru</span>
              </span>
            </div>
            <div className="site-footer-contact-item">
              <svg className="site-contact-icon" viewBox="0 0 24 24" aria-hidden="true">
                <path d="M5 3h4l2 5-3 2a15 15 0 0 0 6 6l2-3 5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 5a2 2 0 0 1 2-2Z" />
              </svg>
              <span>
                <strong>Phone Numbers</strong>
                <span>
                  <a href="tel:9742446492">9742446492</a>, <a href="tel:8095042235">8095042235</a>
                </span>
              </span>
            </div>
            <div className="site-footer-contact-item">
              <svg className="site-contact-icon" viewBox="0 0 24 24" aria-hidden="true">
                <rect x="3" y="5" width="18" height="14" rx="2" />
                <path d="m4 7 8 6 8-6" />
              </svg>
              <span>
                <strong>Zavetra email address</strong>
                <a href="mailto:zavetratech@gmail.com">zavetratech@gmail.com</a>
              </span>
            </div>
          </address>
        </div>
        <div className="site-footer-bottom">Pharmacy operations</div>
      </div>
    </footer>
  );
}
