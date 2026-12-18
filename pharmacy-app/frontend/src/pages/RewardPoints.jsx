import LoyaltyLookup from '../components/LoyaltyLookup';

export default function RewardPoints() {
  return (
    <>
      <div className="head">
        <div>
          <h1>Customer reward points</h1>
          <p className="import-help">Search a customer by mobile number to see their points.</p>
        </div>
      </div>
      <LoyaltyLookup />
    </>
  );
}
