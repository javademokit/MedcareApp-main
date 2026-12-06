export default function SiteFooter() {
  return (
    <footer className="site-footer">
      <div className="site-footer-content">
        <div className="site-footer-main">
          <div className="site-footer-brand">
            <img src="/pharmaone-360.png" alt="" />
            <strong className="site-footer-brand-name">PharmaOne 360</strong>
            <p>&copy; {new Date().getFullYear()} PharmaOne 360. All rights reserved.</p>
          </div>
          <address className="site-footer-contact" aria-label="Hospital contact details">
            <div className="site-footer-contact-item">
              <svg className="site-contact-icon" viewBox="0 0 24 24" aria-hidden="true">
                <path d="M20 10c0 5-8 12-8 12S4 15 4 10a8 8 0 1 1 16 0Z" />
                <circle cx="12" cy="10" r="2.5" />
              </svg>
              <span><strong>Hospital address</strong><span>Whitefield, Bengaluru</span></span>
            </div>
            <div className="site-footer-contact-item">
              <svg className="site-contact-icon" viewBox="0 0 24 24" aria-hidden="true">
                <path d="M5 3h4l2 5-3 2a15 15 0 0 0 6 6l2-3 5 2v4a2 2 0 0 1-2 2A16 16 0 0 1 3 5a2 2 0 0 1 2-2Z" />
              </svg>
              <span><strong>Toll-free number</strong><a href="tel:18000555422">18000555422</a></span>
            </div>
            <div className="site-footer-contact-item">
              <svg className="site-contact-icon" viewBox="0 0 24 24" aria-hidden="true">
                <rect x="3" y="5" width="18" height="14" rx="2" />
                <path d="m4 7 8 6 8-6" />
              </svg>
              <span><strong>Hospital email</strong><a href="mailto:admin@medora.local">admin@medora.local</a></span>
            </div>
          </address>
        </div>
        <div className="site-footer-bottom">Pharmacy operations</div>
      </div>
    </footer>
  );
}
