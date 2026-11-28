/** Current speed with the posted limit (OSM maxspeed) beside it; turns red when over. */
export function SpeedBubble({ speedKmh, limit }: { speedKmh: number; limit?: number }) {
  const v = Math.round(speedKmh);
  const over = limit !== undefined && v > limit + 2;
  return (
    <div className={`speed ${over ? 'over' : ''}`}>
      <div className="speed-now" aria-label={`Speed ${v} kilometres per hour`}>
        <span className="speed-value">{v}</span>
        <span className="speed-unit">km/h</span>
      </div>
      {limit !== undefined ? (
        <div className="speed-limit" aria-label={`Speed limit ${limit}`}>
          {limit}
        </div>
      ) : (
        <div className="speed-limit unknown" title="No speed limit in OpenStreetMap for this road">
          –
        </div>
      )}
    </div>
  );
}
