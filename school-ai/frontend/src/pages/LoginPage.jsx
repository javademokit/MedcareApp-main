import art from '../assets/login-school.svg';

/** The picture and form shared by the admin and student sign-in pages. Replace login-school.svg to use another picture. */
export default function LoginPage({ children }) {
  return (
    <div className="login-page">
      <img className="login-art" src={art} alt="Students in uniform standing in front of their school" />
      <main className="portal-login">{children}</main>
    </div>
  );
}
